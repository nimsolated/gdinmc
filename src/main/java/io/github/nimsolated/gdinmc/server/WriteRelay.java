package io.github.nimsolated.gdinmc.server;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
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
            int code = Actions.fits(op, bytes) ? RULES.typedWrite(uuid, level, host, server.getTickCount(), settings) : Actions.INVALID;
            String detail = "";
            if (code == Actions.OK) {
                try {
                    code = apply(player, WriteRules.mayChangeOtherPlayers(settings, host), op,
                            body.slice(at + Actions.ACTION_HEADER_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN));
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
     * Applies one of {@code player}'s actions, which the rules let through and whose payload fits its op, and gives its result. A
     * block goes into the player's level, and an entity must be one the server pairs the player with, or the player itself. Open to
     * {@link ServerStartCheck}.
     */
    static int apply(ServerPlayer player, boolean mayChangeOtherPlayers, int op, ByteBuffer payload) {
        if (op == Actions.SET_BLOCK) {
            return setBlock(player.serverLevel(), payload);
        }
        if (!Actions.targetsEntity(op)) {
            return apply(player.server, op, payload);
        }
        Entity entity = paired(player, payload.getInt(0));
        if (entity == null) {
            return Actions.NOT_FOUND;
        }
        if (entity instanceof ServerPlayer && entity != player && !mayChangeOtherPlayers) {
            return Actions.OTHER_PLAYER;
        }
        return switch (op) {
            case Actions.TELEPORT -> teleport(entity, payload.getDouble(4), payload.getDouble(12), payload.getDouble(20), entity.getYRot(),
                    entity.getXRot());
            case Actions.LOOK -> teleport(entity, entity.getX(), entity.getY(), entity.getZ(), payload.getFloat(4), payload.getFloat(8));
            case Actions.VELOCITY -> {
                Vec3 velocity = new Vec3(payload.getDouble(4), payload.getDouble(12), payload.getDouble(20));
                // Past 10 blocks a tick, as Minecraft drops a saved entity's motion, since a move gathers every block along its path.
                if (!(Math.abs(velocity.x) <= MAX_VELOCITY && Math.abs(velocity.y) <= MAX_VELOCITY && Math.abs(velocity.z) <= MAX_VELOCITY)) {
                    yield Actions.INVALID;
                }
                entity.setDeltaMovement(velocity);
                // So the server sends the new motion to the clients, the entity's own included, as a knockback does.
                entity.hurtMarked = true;
                yield Actions.OK;
            }
            case Actions.CUSTOM_NAME -> {
                if (entity instanceof Player) {
                    yield Actions.INVALID;
                }
                entity.setCustomName(payload.get(4) == 0 ? null
                        : Component.literal(StandardCharsets.UTF_8.decode(payload.slice(5, payload.limit() - 5)).toString()));
                yield Actions.OK;
            }
            case Actions.FLAG -> {
                boolean on = payload.get(5) != 0;
                switch (payload.get(4)) {
                    case Actions.GLOWING -> entity.setGlowingTag(on);
                    case Actions.INVISIBLE -> entity.setInvisible(on);
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.TICKS -> {
                int ticks = payload.getInt(5);
                if (ticks < 0) {
                    yield Actions.INVALID;
                }
                switch (payload.get(4)) {
                    case Actions.FIRE -> entity.setRemainingFireTicks(ticks);
                    case Actions.FROZEN -> entity.setTicksFrozen(ticks);
                    case Actions.AIR -> entity.setAirSupply(Math.min(ticks, entity.getMaxAirSupply()));
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.VEHICLE -> {
                if (payload.getInt(4) == -1) {
                    entity.stopRiding();
                    yield Actions.OK;
                }
                Entity vehicle = paired(player, payload.getInt(4));
                if (vehicle == null) {
                    yield Actions.NOT_FOUND;
                }
                // A forced ride checks for loops only above the vehicle, so an entity would ride itself.
                if (vehicle == entity) {
                    yield Actions.INVALID;
                }
                if (vehicle instanceof ServerPlayer && vehicle != player && !mayChangeOtherPlayers) {
                    yield Actions.OTHER_PLAYER;
                }
                // Forced, as /ride does, so a pig needs no saddle. It still refuses itself, its own passengers and a vehicle in another level.
                yield entity.startRiding(vehicle, true) ? Actions.OK : Actions.INVALID;
            }
            case Actions.LEASH -> {
                if (!(entity instanceof Leashable leashable)) {
                    yield Actions.INVALID;
                }
                if (payload.getInt(4) == -1) {
                    leashable.dropLeash(true, false);
                    yield Actions.OK;
                }
                Entity holder = paired(player, payload.getInt(4));
                if (holder == null) {
                    yield Actions.NOT_FOUND;
                }
                if (holder == entity) {
                    yield Actions.INVALID;
                }
                if (holder instanceof ServerPlayer && holder != player && !mayChangeOtherPlayers) {
                    yield Actions.OTHER_PLAYER;
                }
                leashable.setLeashedTo(holder, true);
                yield Actions.OK;
            }
            default -> Actions.INVALID;
        };
    }

    /** The most a write may set an entity's velocity to along each axis, in blocks a tick. */
    private static final double MAX_VELOCITY = 10;

    /** The entity with network id {@code id} in {@code player}'s level, if it is the player or the server pairs the player with it. */
    private static @Nullable Entity paired(ServerPlayer player, int id) {
        Entity entity = player.serverLevel().getEntity(id);
        return entity != null && (entity == player || player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(entity).contains(player))
                ? entity : null;
    }

    /** Moves and turns {@code entity} in its level as {@code /tp} does. */
    private static int teleport(Entity entity, double x, double y, double z, float yaw, float pitch) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !Level.isInSpawnableBounds(BlockPos.containing(x, y, z))) {
            return Actions.INVALID;
        }
        if (!entity.teleportTo((ServerLevel) entity.level(), x, y, z, Set.of(), Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch))) {
            return Actions.INVALID;
        }
        if (entity instanceof LivingEntity living) {
            living.setYBodyRot(Mth.wrapDegrees(yaw));
        }
        // As /tp: a teleport ends a fall and a mob's path.
        if (!(entity instanceof LivingEntity living) || !living.isFallFlying()) {
            entity.setDeltaMovement(entity.getDeltaMovement().multiply(1, 0, 1));
            entity.setOnGround(true);
        }
        if (entity instanceof PathfinderMob mob) {
            mob.getNavigation().stop();
        }
        return Actions.OK;
    }

    /** Sets a block as {@code /setblock} does, where the level has the chunk loaded. A text that does not parse throws its reason. */
    private static int setBlock(ServerLevel level, ByteBuffer payload) {
        BlockPos pos = new BlockPos(payload.getInt(0), payload.getInt(4), payload.getInt(8));
        BlockState state;
        try {
            state = BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK),
                    StandardCharsets.UTF_8.decode(payload.slice(12, payload.limit() - 12)).toString(), false).blockState();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) {
            return Actions.NOT_FOUND;
        }
        // As /setblock: a container's items go with it rather than drop.
        Clearable.tryClear(level.getBlockEntity(pos));
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        level.blockUpdated(pos, state.getBlock());
        return Actions.OK;
    }

    /** Applies one action to the world as a whole, whose payload fits its op, and gives its result. Open to {@link ServerStartCheck}. */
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
        return new WriteRules.Settings(ServerConfig.GAME_WRITES.get(), ServerConfig.WRITE_PERMISSION_LEVEL.get(),
                ServerConfig.WRITE_OTHER_PLAYERS.get());
    }
}
