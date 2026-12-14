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
import io.github.nimsolated.gdinmc.watch.PictureTiles;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Rect;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Tile;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
 * while its Owner has it in Focus. Blocks hide it, unlike the player's own monitor. A picture comes in {@link PictureTiles}, and they
 * are another player's data: only JPEGs of their place in a picture no server refuses are decoded, away from the render thread, and
 * each update gets a confirmation, so the server sends the next.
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

    /** For the client test run. */
    private static int updatesHandled;
    private static int tilesShown;

    private record Decoded(Rect rect, ByteBuffer pixels) {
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

    /** Updates handled and the tiles shown since the game started. For the client test run. */
    static int updatesHandled() {
        return updatesHandled;
    }

    static int tilesShown() {
        return tilesShown;
    }

    /**
     * Tiles of an Owner's picture, on the client thread. They show once all are decoded, if the same panel is still there and has the
     * rest of that picture: the tiles of a picture of a new size come all together.
     */
    public static void tiles(UUID owner, PictureSize size, List<Tile> tiles) {
        Watched watched = WATCHED.get(owner);
        if (watched == null) {
            confirm(owner);
            return;
        }
        CompletableFuture.supplyAsync(() -> decode(size, tiles), Util.ioPool()).whenCompleteAsync((decoded, error) -> {
            if (decoded == null) {
                if (WARNED.add(owner)) {
                    LOGGER.warn("Dropped {} tiles from {} that are not JPEGs of their place in a {}x{} picture of at most {}x{}",
                            tiles.size(), owner, size.width(), size.height(), WatchLimits.CEILING.maxSize().width(),
                            WatchLimits.CEILING.maxSize().height(), error);
                }
            } else {
                try {
                    EditorTexture picture = watched.picture;
                    boolean sameSize = picture != null && picture.width() == size.width() && picture.height() == size.height();
                    if (WATCHED.get(owner) == watched && (sameSize || decoded.size() == PictureTiles.COUNT)) {
                        if (picture == null) {
                            picture = new EditorTexture();
                            watched.picture = picture;
                        }
                        for (Decoded tile : decoded) {
                            Rect rect = tile.rect();
                            picture.uploadPart(tile.pixels(), size.width(), size.height(), rect.x(), rect.y(), rect.width(),
                                    rect.height());
                        }
                        tilesShown += decoded.size();
                    }
                } finally {
                    decoded.forEach(tile -> STBImage.stbi_image_free(tile.pixels()));
                }
            }
            updatesHandled++;
            confirm(owner);
        }, Minecraft.getInstance());
    }

    /** The RGBA pixels of each tile, or null when one is not a JPEG of its place, comes twice or lies in a picture no server allows. */
    private static @Nullable List<Decoded> decode(PictureSize size, List<Tile> tiles) {
        if (!PictureTiles.allowed(size, WatchLimits.CEILING.maxSize())) {
            return null;
        }
        List<Decoded> decoded = new ArrayList<>(tiles.size());
        boolean complete = false;
        try {
            int seen = 0;
            for (Tile tile : tiles) {
                int index = tile.index();
                if (index < 0 || index >= PictureTiles.COUNT || (seen & 1 << index) != 0) {
                    return null;
                }
                seen |= 1 << index;
                Rect rect = PictureTiles.rect(size, index);
                ByteBuffer pixels = decodeJpeg(tile.jpeg(), rect);
                if (pixels == null) {
                    return null;
                }
                decoded.add(new Decoded(rect, pixels));
            }
            complete = true;
            return decoded;
        } finally {
            if (!complete) {
                decoded.forEach(tile -> STBImage.stbi_image_free(tile.pixels()));
            }
        }
    }

    /** The RGBA pixels, or null when the bytes are not a JPEG of the tile's size. Checks the size before anything is allocated. */
    private static @Nullable ByteBuffer decodeJpeg(byte[] jpeg, Rect rect) {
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
            if (!STBImage.stbi_info_from_memory(bytes, width, height, channels) || width.get(0) != rect.width()
                    || height.get(0) != rect.height()) {
                return null;
            }
            return STBImage.stbi_load_from_memory(bytes, width, height, channels, CHANNELS);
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
