package io.github.nimsolated.gdinmc.server;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ServerConfig;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorStatePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorTilesPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.PictureCreditPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.PictureReceivedPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.ViewerPreferencePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchAllowListPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchAllowRulesPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatcherCountPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchedMonitorPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchedTilesPayload;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.PictureTiles;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import io.github.nimsolated.gdinmc.watch.WatchRules;
import io.github.nimsolated.gdinmc.watch.WatchRules.Spot;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Watching on the server, dedicated or integrated: Owners send where their monitor floats, and {@link WatchRules} decides which
 * Viewers get it. Everything here runs on the server thread, where NeoForge runs the payload handlers too.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class WatchRelay {

    private static final WatchRules RULES = new WatchRules();
    /** Reused every tick. */
    private static final Map<UUID, Spot> PLAYERS = new HashMap<>();

    private WatchRelay() {
    }

    /** The sender is the connection's player: no payload names who sent it. */
    public static void onState(MonitorStatePayload payload, IPayloadContext context) {
        RULES.state(context.player().getUUID(), payload.visible() ? payload.state() : null);
    }

    /** An update without a credit, with a tile too large or from a player nobody may watch is dropped. */
    public static void onTiles(MonitorTilesPayload payload, IPayloadContext context) {
        RULES.tiles(context.player().getUUID(), payload.size(), payload.tiles());
    }

    public static void onViewerPreference(ViewerPreferencePayload payload, IPayloadContext context) {
        RULES.showOthers(context.player().getUUID(), payload.showOthers());
    }

    public static void onAllowList(WatchAllowListPayload payload, IPayloadContext context) {
        RULES.allowedViewers(context.player().getUUID(), payload.names(), false);
    }

    public static void onAllowRules(WatchAllowRulesPayload payload, IPayloadContext context) {
        RULES.allowedViewers(context.player().getUUID(), payload.names(), payload.team());
    }

    public static void onReceived(PictureReceivedPayload payload, IPayloadContext context) {
        RULES.received(context.player().getUUID(), payload.owner());
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (RULES.isEmpty()) {
            return;
        }
        // Read every tick, so a reloaded config applies at once without NeoForge's reload event, which comes on another thread.
        RULES.limits(ServerConfig.WATCH_RANGE.get(), ServerConfig.MAX_PICTURE_WIDTH.get(), ServerConfig.MAX_PICTURE_HEIGHT.get(),
                ServerConfig.MAX_PICTURE_KILOBYTES.get() * 1024, ServerConfig.TICKS_BETWEEN_PICTURES.get());
        MinecraftServer server = event.getServer();
        PLAYERS.clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection.hasChannel(WatchedMonitorPayload.TYPE)) {
                // A panel would give away where a spectator or an invisible player is.
                PLAYERS.put(player.getUUID(), new Spot(player.level(), player.getX(), player.getY(), player.getZ(),
                        !player.isSpectator() && !player.isInvisible(), player.getGameProfile().getName(), player.getTeam()));
            }
        }
        RULES.tick(PLAYERS, new WatchRules.Out() {
            @Override
            public void show(UUID viewer, UUID owner, MonitorState state) {
                send(server, viewer, WatchedMonitorPayload.shown(owner, state));
            }

            @Override
            public void hide(UUID viewer, UUID owner) {
                send(server, viewer, WatchedMonitorPayload.hidden(owner));
            }

            @Override
            public void credit(UUID owner, WatchLimits limits) {
                send(server, owner, PictureCreditPayload.of(limits));
            }

            @Override
            public void tiles(UUID viewer, UUID owner, PictureSize size, List<PictureTiles.Tile> tiles) {
                send(server, viewer, new WatchedTilesPayload(owner, size.width(), size.height(), tiles));
            }

            @Override
            public void viewers(UUID owner, int count) {
                ServerPlayer player = server.getPlayerList().getPlayer(owner);
                // An Owner on an older GDinMC lacks this channel, and sending on a missing channel throws.
                if (player != null && player.connection.hasChannel(WatcherCountPayload.TYPE)) {
                    PacketDistributor.sendToPlayer(player, new WatcherCountPayload(count));
                }
            }
        });
    }

    private static void send(MinecraftServer server, UUID to, CustomPacketPayload payload) {
        ServerPlayer player = server.getPlayerList().getPlayer(to);
        if (player != null) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        RULES.logout(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RULES.clear();
        PLAYERS.clear();
    }
}
