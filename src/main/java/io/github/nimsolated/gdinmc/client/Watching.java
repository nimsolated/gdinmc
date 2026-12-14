package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorStatePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Watching, on the Owner's side: {@code J} lets the players near the Owner see their Editor Monitor while it is in the world. It is
 * off after every join. The server decides who is near (see {@code WatchRelay}); this side only sends where the monitor floats.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class Watching {

    private static boolean on;
    private static MonitorStatePayload lastSent = MonitorStatePayload.HIDDEN;

    private Watching() {
    }

    public static boolean isOn() {
        return on;
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        turnOff();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        turnOff();
    }

    private static void turnOff() {
        on = false;
        lastSent = MonitorStatePayload.HIDDEN;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener connection = minecraft.getConnection();
        boolean serverWatches = connection != null && connection.hasChannel(MonitorStatePayload.TYPE);
        while (KeyMappings.TOGGLE_WATCHING.consumeClick()) {
            if (minecraft.screen != null || minecraft.level == null || minecraft.player == null) {
                continue;
            }
            if (serverWatches) {
                on = !on;
            }
            String message = !serverWatches ? "gdinmc.message.watching_unsupported" : on ? "gdinmc.message.watching_on"
                    : "gdinmc.message.watching_off";
            minecraft.player.displayClientMessage(Component.translatable(message), true);
        }
        if (!serverWatches) {
            return;
        }
        MonitorStatePayload state = state(minecraft);
        if (!state.equals(lastSent)) {
            PacketDistributor.sendToServer(state);
            lastSent = state;
        }
    }

    /** Viewers see the panel at rest, in Focus too, but not while it is hidden, covered by the Editor Screen or its editor ended. */
    private static MonitorStatePayload state(Minecraft minecraft) {
        EditorSession session = EditorSessions.current();
        if (!on || !EditorMonitor.inWorld(minecraft) || session == null || session.state() == EditorSession.State.ENDED) {
            return MonitorStatePayload.HIDDEN;
        }
        return new MonitorStatePayload(true, EditorMonitor.anchorYaw(), ClientConfig.MONITOR_WIDTH.get(),
                ClientConfig.MONITOR_DISTANCE.get());
    }
}
