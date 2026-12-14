package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.network.WatchPayloads.PictureReceivedPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.ViewerPreferencePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchedMonitorPayload;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Watching, on the Viewer's side: the Editor Monitors of the Owners near this player, as the server sends them. Each floats in front
 * of its Owner as the Owner's own does, with the newest picture of the Owner's editor, or dark until the first arrives, and framed
 * while its Owner has it in Focus. Blocks hide it, unlike the player's own monitor. A picture is another player's data: only a JPEG
 * of at most 640x360 is decoded, away from the render thread, and each gets a confirmation, so the server sends the next.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class WatchedMonitors {

    private static final Logger LOGGER = LogUtils.getLogger();
    /** Height over width, as in a 16:9 window. */
    private static final double ASPECT = 9.0 / 16.0;
    private static final int CHANNELS = 4;
    /** The frame round a panel whose Owner has it in Focus, which the client test run looks for. */
    static final int FOCUS_FRAME_COLOUR = 0xFF478CBF;

    private static final class Watched {
        MonitorState state;
        double yaw;
        double previousYaw;
        /** Made at the first picture, and released when the panel goes. */
        @Nullable EditorTexture picture;

        Watched(MonitorState state) {
            this.state = state;
            yaw = state.anchorYaw();
            previousYaw = yaw;
        }
    }

    private static final Map<UUID, Watched> WATCHED = new HashMap<>();
    /** Owners whose bad picture was logged, so a broken or hostile client fills no log. */
    private static final Set<UUID> WARNED = new HashSet<>();
    /** The server's view of this player's Show other players' Editor Monitors, which it takes as on at each join. */
    private static boolean showOthersSent = true;

    private record Decoded(ByteBuffer pixels, int width, int height) {
    }

    private WatchedMonitors() {
    }

    /** The server's word, on the client thread. */
    public static void received(WatchedMonitorPayload payload) {
        // The server may have sent this before it read the player's opt-out.
        if (payload.visible() && ClientConfig.SHOW_OTHER_MONITORS.get()) {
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
        Watched watched = WATCHED.remove(owner);
        if (watched != null && watched.picture != null) {
            watched.picture.releaseId();
        }
    }

    static int count() {
        return WATCHED.size();
    }

    /** The size of an Owner's picture on this client, or null before the first. For the client test run. */
    static @Nullable PictureSize pictureSize(UUID owner) {
        Watched watched = WATCHED.get(owner);
        return watched == null || watched.picture == null ? null : new PictureSize(watched.picture.width(), watched.picture.height());
    }

    /** A picture of an Owner's editor, on the client thread. It shows once decoded, if the same panel is still there. */
    public static void picture(UUID owner, byte[] jpeg) {
        Watched watched = WATCHED.get(owner);
        if (watched == null) {
            confirm(owner);
            return;
        }
        CompletableFuture.supplyAsync(() -> decode(jpeg), Util.ioPool()).whenCompleteAsync((decoded, error) -> {
            if (decoded == null) {
                if (WARNED.add(owner)) {
                    LOGGER.warn("Dropped a picture of {} bytes from {} that is not a JPEG of at most {}x{}", jpeg.length, owner,
                            PictureSize.MAX_WIDTH, PictureSize.MAX_HEIGHT, error);
                }
            } else {
                try {
                    if (WATCHED.get(owner) == watched) {
                        if (watched.picture == null) {
                            watched.picture = new EditorTexture();
                        }
                        watched.picture.upload(decoded.pixels(), decoded.width(), decoded.height());
                    }
                } finally {
                    STBImage.stbi_image_free(decoded.pixels());
                }
            }
            confirm(owner);
        }, Minecraft.getInstance());
    }

    /** The RGBA pixels, or null when the bytes are not a JPEG or larger than 640x360. Checks the size before anything is allocated. */
    private static @Nullable Decoded decode(byte[] jpeg) {
        // Only the JPEG decoder ever sees these bytes, not stb's decoders for other formats.
        if (jpeg.length < 3 || jpeg[0] != (byte) 0xFF || jpeg[1] != (byte) 0xD8 || jpeg[2] != (byte) 0xFF) {
            return null;
        }
        ByteBuffer bytes = MemoryUtil.memAlloc(jpeg.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            bytes.put(jpeg).flip();
            IntBuffer width = stack.mallocInt(1);
            IntBuffer height = stack.mallocInt(1);
            IntBuffer channels = stack.mallocInt(1);
            if (!STBImage.stbi_info_from_memory(bytes, width, height, channels) || !new PictureSize(width.get(0), height.get(0)).allowed()) {
                return null;
            }
            ByteBuffer pixels = STBImage.stbi_load_from_memory(bytes, width, height, channels, CHANNELS);
            return pixels == null ? null : new Decoded(pixels, width.get(0), height.get(0));
        } finally {
            MemoryUtil.memFree(bytes);
        }
    }

    private static void confirm(UUID owner) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection != null && connection.hasChannel(PictureReceivedPayload.TYPE)) {
            PacketDistributor.sendToServer(new PictureReceivedPayload(owner));
        }
    }

    /** The newest yaw takes effect at the tick, so the panel swings smoothly between ticks. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        boolean showOthers = ClientConfig.SHOW_OTHER_MONITORS.get();
        if (!showOthers && !WATCHED.isEmpty()) {
            for (UUID owner : Set.copyOf(WATCHED.keySet())) {
                hidden(owner);
            }
        }
        if (showOthers != showOthersSent) {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            if (connection != null && connection.hasChannel(ViewerPreferencePayload.TYPE)) {
                PacketDistributor.sendToServer(new ViewerPreferencePayload(showOthers));
                showOthersSent = showOthers;
            }
        }
        for (Watched watched : WATCHED.values()) {
            watched.previousYaw = watched.yaw;
            watched.yaw = watched.state.anchorYaw();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        for (UUID owner : Set.copyOf(WATCHED.keySet())) {
            hidden(owner);
        }
        WARNED.clear();
        showOthersSent = true;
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
            EditorMonitor.draw(minecraft, event, panel, watched.picture, null, true, watched.state.focused() ? FOCUS_FRAME_COLOUR : 0);
        }
    }
}
