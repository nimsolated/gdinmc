package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorStatePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorTilesPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.PictureCreditPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchAllowListPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchAllowRulesPayload;
import io.github.nimsolated.gdinmc.watch.PictureCredit;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Watching, on the Owner's side: {@code J} lets the players near the Owner see their Editor Monitor while it is in the world. It is
 * off after every join. The server decides who is near (see {@code WatchRelay}); this side sends where the monitor floats, and for
 * each credit the server gives, the tiles of the editor's picture that changed.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class Watching {

    private static boolean on;
    private static MonitorStatePayload lastSent = MonitorStatePayload.HIDDEN;
    /** The server asked for a picture within its limits: a Viewer is near. */
    private static final PictureCredit CREDIT = new PictureCredit();
    private static PictureEncoder encoder = new PictureEncoder();
    /** The server forgets the list and the team option at logout, so they go again after each join. */
    private static List<? extends String> allowedSent = List.of();
    private static boolean teamSent;
    /** The server's count of Viewers, as the sign draws it. */
    private static String watchers = "0";
    /** Made at the first draw: an item stack made while the mod loads finds the item's components not bound yet. */
    private static ItemStack signIcon = ItemStack.EMPTY;

    private Watching() {
    }

    public static boolean isOn() {
        return on;
    }

    /** The server's credit, on the client thread. */
    public static void credit(PictureCreditPayload payload) {
        CREDIT.give(payload.maxSize(), payload.maxBytes());
    }

    /** The server's count of the Viewers who see the monitor, on the client thread. */
    public static void watchers(int count) {
        watchers = Integer.toString(count);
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
        CREDIT.drop();
        allowedSent = List.of();
        teamSent = false;
        watchers = "0";
        // Drops the last session and the frame buffers; an encode still running finishes into nothing.
        encoder = new PictureEncoder();
    }

    @SubscribeEvent
    public static void registerSign(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, "watching_sign"),
                (graphics, delta) -> drawSign(graphics));
    }

    /**
     * While Watching is on, an Ender Eye and the count of Viewers in the top-left corner. The Editor Screen covers it; Focus hides
     * the rest of the HUD and draws it alone.
     */
    static void drawSign(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!on || minecraft.options.hideGui) {
            return;
        }
        if (signIcon.isEmpty()) {
            signIcon = new ItemStack(Items.ENDER_EYE);
        }
        graphics.renderItem(signIcon, 4, 4);
        graphics.drawString(minecraft.font, watchers, 22, 8, 0xFFFFFFFF);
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
        // Before the state, so no Viewer the list leaves out gets the panel first.
        List<? extends String> allowed = ClientConfig.ALLOWED_VIEWERS.get();
        boolean team = ClientConfig.ALLOW_TEAM_VIEWERS.get();
        if (!allowed.equals(allowedSent) || team != teamSent) {
            if (connection.hasChannel(WatchAllowRulesPayload.TYPE)) {
                PacketDistributor.sendToServer(new WatchAllowRulesPayload(List.copyOf(allowed), team));
            } else if (connection.hasChannel(WatchAllowListPayload.TYPE)) {
                // An older server knows no teams. There a name no player can have lets nobody in, where an empty list lets everyone.
                PacketDistributor.sendToServer(new WatchAllowListPayload(team && allowed.isEmpty() ? List.of("") : List.copyOf(allowed)));
            }
            allowedSent = allowed;
            teamSent = team;
        }
        MonitorStatePayload state = state(minecraft);
        if (!state.equals(lastSent)) {
            if (state.visible() && !lastSent.visible()) {
                // The server dropped the last picture when the monitor went, so the editor's picture goes again even if it is the same.
                encoder.reset();
            }
            PacketDistributor.sendToServer(state);
            lastSent = state;
        }
        EditorSession session = EditorSessions.current();
        if (!state.visible() || session == null) {
            CREDIT.drop();
        } else if (CREDIT.held()) {
            // The Owner's own panel asks for frames only while they look at it, and Viewers need them either way.
            session.requestFrame();
            PictureEncoder current = encoder;
            PictureSize maxSize = CREDIT.maxSize();
            int maxBytes = CREDIT.maxBytes();
            current.encode(session, maxSize, maxBytes, picture -> {
                // A credit with other limits that came during the encode waits for the next one, for the limits the server checks.
                if (!lastSent.visible() || current != encoder || !CREDIT.take(maxSize, maxBytes)) {
                    return false;
                }
                // Sent even without tiles, which hands the credit back: an unchanged editor is checked again at the next credit.
                PacketDistributor.sendToServer(new MonitorTilesPayload(picture.size().width(), picture.size().height(), picture.tiles()));
                return true;
            });
        }
    }

    /**
     * Viewers see the panel at rest, in Focus too, but not while it is hidden, covered by the Editor Screen or its editor ended. Focus
     * is the screen, not the eased move, so it goes out once when it starts and once when it ends.
     */
    private static MonitorStatePayload state(Minecraft minecraft) {
        EditorSession session = EditorSessions.current();
        if (!on || !EditorMonitor.inWorld(minecraft) || session == null || session.state() == EditorSession.State.ENDED) {
            return MonitorStatePayload.HIDDEN;
        }
        return new MonitorStatePayload(true, EditorMonitor.anchorYaw(), ClientConfig.MONITOR_WIDTH.get(),
                ClientConfig.MONITOR_DISTANCE.get(), minecraft.screen instanceof MonitorFocusScreen);
    }
}
