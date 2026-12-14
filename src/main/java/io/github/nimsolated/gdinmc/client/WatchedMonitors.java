package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchedMonitorPayload;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Watching, on the Viewer's side: the Editor Monitors of the Owners near this player, as the server sends them. Each floats in front
 * of its Owner as the Owner's own does, as a dark panel for now. Blocks hide it, unlike the player's own monitor.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class WatchedMonitors {

    /** Height over width, as in a 16:9 window. */
    private static final double ASPECT = 9.0 / 16.0;

    private static final class Watched {
        MonitorState state;
        double yaw;
        double previousYaw;

        Watched(MonitorState state) {
            this.state = state;
            yaw = state.anchorYaw();
            previousYaw = yaw;
        }
    }

    private static final Map<UUID, Watched> WATCHED = new HashMap<>();

    private WatchedMonitors() {
    }

    /** The server's word, on the client thread. */
    public static void received(WatchedMonitorPayload payload) {
        if (payload.visible()) {
            shown(payload.owner(), payload.state());
        } else {
            hidden(payload.owner());
        }
    }

    static void shown(UUID owner, MonitorState state) {
        Watched watched = WATCHED.get(owner);
        if (watched == null) {
            WATCHED.put(owner, new Watched(state));
        } else {
            watched.state = state;
        }
    }

    static void hidden(UUID owner) {
        WATCHED.remove(owner);
    }

    static int count() {
        return WATCHED.size();
    }

    /** The newest yaw takes effect at the tick, so the panel swings smoothly between ticks. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        for (Watched watched : WATCHED.values()) {
            watched.previousYaw = watched.yaw;
            watched.yaw = watched.state.anchorYaw();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WATCHED.clear();
    }

    /** One pass with depth writes, after the entities: blocks and anything nearer hide the panel, as they would a real thing. */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || WATCHED.isEmpty() || minecraft.level == null
                || minecraft.player == null) {
            return;
        }
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (Map.Entry<UUID, Watched> entry : WATCHED.entrySet()) {
            Player owner = minecraft.level.getPlayerByUUID(entry.getKey());
            if (owner == null || owner.isInvisibleTo(minecraft.player)) {
                continue;
            }
            Watched watched = entry.getValue();
            Vec3 eyes = owner.getEyePosition(partialTick);
            double yaw = watched.previousYaw + MonitorPlacement.wrapDegrees(watched.yaw - watched.previousYaw) * partialTick;
            MonitorPanel panel = MonitorPanel.floating(eyes.x, eyes.y, eyes.z, yaw, watched.state.distance(), watched.state.width(),
                    ASPECT);
            EditorMonitor.draw(minecraft, event, panel, null, null, true);
        }
    }
}
