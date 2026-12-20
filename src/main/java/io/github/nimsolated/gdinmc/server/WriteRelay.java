package io.github.nimsolated.gdinmc.server;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ServerConfig;
import io.github.nimsolated.gdinmc.network.WritePayloads;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionResultsPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionsPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.WriteStatePayload;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.writing.WriteRules;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;

/**
 * A game changing Minecraft, on the server, dedicated or integrated (ADR 0010). It applies each action a player's client sends as
 * {@link WriteRules} decides, through the setter Minecraft's own command uses, and answers every action with its result. It tells each
 * subscriber what their games may change, at the subscribe and whenever that changes. Everything here runs on the server thread,
 * where NeoForge runs the payload handlers too.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class WriteRelay {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WriteRules RULES = new WriteRules();
    /** Reused by every body of results, so it grows to the largest and stays. A reply copies it. */
    private static ByteBuffer results = ByteBuffer.allocate(256);
    private static boolean warned;
    private static final WriteRules.Out OUT = (player, flags) -> {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer to = server == null ? null : server.getPlayerList().getPlayer(player);
        if (to != null && to.connection.hasChannel(WriteStatePayload.TYPE)) {
            PacketDistributor.sendToPlayer(to, new WriteStatePayload(flags));
        }
    };

    private WriteRelay() {
    }

    /** From {@link ReadRelay#onSubscribe}: one subscription covers reading and writing. */
    static void onSubscribe(ServerPlayer player, boolean on) {
        RULES.subscribe(player.getUUID(), on, flags(player, settings()), OUT);
    }

    /**
     * The sender's actions. Each is answered: applied, refused, or {@link Actions#INVALID} for an op or payload this server does not
     * know. A body that breaks the format is dropped, and logged once.
     */
    public static void onActions(GameActionsPayload payload, IPayloadContext context) {
        ServerPlayer player = (ServerPlayer) context.player();
        ByteBuffer body = ByteBuffer.wrap(payload.body());
        int count;
        try {
            count = Actions.check(body);
        } catch (ProtocolException e) {
            if (!warned) {
                warned = true;
                LOGGER.warn("Dropped game actions from {} that break their format", player.getGameProfile().getName(), e);
            }
            return;
        }
        MinecraftServer server = player.server;
        WriteRules.Settings settings = settings();
        UUID uuid = player.getUUID();
        int level = server.getProfilePermissions(player.getGameProfile());
        boolean host = server.isSingleplayerOwner(player.getGameProfile());
        results = Actions.startResults(results);
        int at = body.position();
        for (int i = 0; i < count; i++) {
            int op = Actions.op(body, at);
            int bytes = Actions.payloadBytes(body, at);
            int code = Actions.fits(op, bytes) ? RULES.worldWrite(uuid, level, host, server.getTickCount(), settings) : Actions.INVALID;
            String detail = "";
            if (code == Actions.OK) {
                try {
                    code = apply(server, op, body.slice(at + Actions.ACTION_HEADER_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN));
                } catch (RuntimeException e) {
                    code = Actions.INVALID;
                    detail = String.valueOf(e.getMessage());
                }
            }
            // Room for every result still to come, so the body stays under the payload's cap whatever the details are.
            int budget = WritePayloads.MAX_RESULTS_BYTES - results.position() - (count - i) * Actions.RESULT_HEADER_BYTES;
            results = Actions.appendResult(results, Actions.request(body, at), code, detail, budget);
            at = Actions.next(body, at);
        }
        context.reply(new GameActionResultsPayload(Arrays.copyOf(results.array(), results.position())));
    }

    /**
     * Applies one action whose payload fits its op, and gives its result. Open to {@link ServerStartCheck}, which has no player to
     * ask the rules for.
     */
    static int apply(MinecraftServer server, int op, ByteBuffer payload) {
        switch (op) {
            case Actions.SET_TIME -> {
                long dayTime = payload.getLong(0);
                if (dayTime < 0) {
                    return Actions.INVALID;
                }
                // As the time command sets it, on every level, then at once to every client rather than at the next second.
                for (ServerLevel level : server.getAllLevels()) {
                    level.setDayTime(dayTime);
                }
                server.forceTimeSynchronization();
            }
            case Actions.SET_WEATHER -> {
                int kind = Byte.toUnsignedInt(payload.get(0));
                int ticks = payload.getInt(1);
                if (kind > Actions.THUNDER || ticks < -1) {
                    return Actions.INVALID;
                }
                // As the weather command sets it, with its default durations.
                ServerLevel overworld = server.overworld();
                if (kind == Actions.CLEAR) {
                    overworld.setWeatherParameters(ticks == -1 ? ServerLevel.RAIN_DELAY.sample(overworld.getRandom()) : ticks, 0, false, false);
                } else {
                    int duration = ticks != -1 ? ticks
                            : (kind == Actions.RAIN ? ServerLevel.RAIN_DURATION : ServerLevel.THUNDER_DURATION).sample(overworld.getRandom());
                    overworld.setWeatherParameters(0, duration, true, kind == Actions.THUNDER);
                }
            }
            default -> {
                return Actions.INVALID;
            }
        }
        return Actions.OK;
    }

    /** A changed permission level or config reaches each subscriber within a tick. */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        WriteRules.Settings settings = settings();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            RULES.update(player.getUUID(), flags(player, settings), OUT);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        RULES.logout(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RULES.clear();
    }

    private static int flags(ServerPlayer player, WriteRules.Settings settings) {
        MinecraftServer server = player.server;
        return WriteRules.flags(settings, server.getProfilePermissions(player.getGameProfile()),
                server.isSingleplayerOwner(player.getGameProfile()));
    }

    private static WriteRules.Settings settings() {
        return new WriteRules.Settings(ServerConfig.GAME_WRITES.get(), ServerConfig.WRITE_PERMISSION_LEVEL.get());
    }
}
