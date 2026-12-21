package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.watch.PictureQuality;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.PictureTiles;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Rect;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Tile;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.stb.STBIWriteCallback;
import org.lwjgl.stb.STBImageResize;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Turns the editor's newest frame into {@link PictureTiles} for Viewers, away from the render thread: copied out of the session, scaled
 * to fit the server's largest {@link PictureSize}, and each tile that changed since the last update sent written as a JPEG at the
 * {@link PictureQuality} that keeps it within its share of the server's byte limit. One encode runs at a time. The buffers are the
 * encoder's own and the garbage collector frees them with it.
 */
final class PictureEncoder {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHANNELS = 4;
    private static final int ALL_TILES = (1 << PictureTiles.COUNT) - 1;

    /**
     * The last frame of this session that was encoded, and the limits it was encoded for. Client thread only, like everything here but
     * the work itself.
     */
    private @Nullable EditorSession lastSession;
    private long lastFrame = -1;
    private @Nullable PictureSize lastMaxSize;
    private int lastMaxBytes;
    private boolean busy;
    private boolean warned;
    /** The size and byte limit of the last update sent, or null when the next must hold every tile. */
    private @Nullable PictureSize sentSize;
    private int sentMaxBytes;
    /** Counts {@link #reset()}, so an encode that started before one never becomes the last update sent. */
    private int resets;

    /** Touched only by the one running encode, and by the client thread between encodes. */
    private @Nullable ByteBuffer frame;
    /** The scaled picture of the running encode, and that of the last update sent. */
    private @Nullable ByteBuffer current;
    private @Nullable ByteBuffer sent;
    private @Nullable ByteBuffer tile;
    private final int[] qualities = new int[PictureTiles.COUNT];

    /** The tiles of one encode, their size and the lowest quality they took. */
    record Picture(PictureSize size, List<Tile> tiles, int quality) {
        int bytes() {
            return tiles.stream().mapToInt(tile -> tile.jpeg().length).sum();
        }
    }

    PictureEncoder() {
        Arrays.fill(qualities, PictureQuality.START);
    }

    /**
     * Starts encoding the session's newest frame and offers its tiles to {@code send} on the client thread, which answers whether it
     * sent them. Nothing is offered when a tile fits at no quality. False when an encode is running or the newest frame was already
     * encoded for these limits.
     */
    boolean encode(EditorSession session, PictureSize maxSize, int maxBytes, Predicate<Picture> send) {
        long newest = session.bytePicturesReceived();
        // A credit with other limits takes the same frame again: an idle editor may draw no other, and the server may hold no picture
        // it can send under them.
        if (busy || newest == 0
                || session == lastSession && newest == lastFrame && maxSize.equals(lastMaxSize) && maxBytes == lastMaxBytes) {
            return false;
        }
        busy = true;
        // Set now, so a frame that fails to encode is not tried again every tick.
        lastSession = session;
        lastFrame = newest;
        lastMaxSize = maxSize;
        lastMaxBytes = maxBytes;
        // The server may have refused the last update under the limits it had then, so after a change the next holds every tile.
        PictureSize base = sentMaxBytes == maxBytes ? sentSize : null;
        int resetsAtStart = resets;
        CompletableFuture.supplyAsync(() -> encodeNewest(session, base, maxSize, maxBytes), Util.ioPool())
                .whenCompleteAsync((result, error) -> {
                    busy = false;
                    if (error != null) {
                        if (!warned) {
                            warned = true;
                            LOGGER.warn("Could not encode the editor's picture for Viewers", error);
                        }
                        return;
                    }
                    if (lastFrame != -1) {
                        // The encode may have read a newer frame. A reset() meanwhile stays, so the next credit sends the frame again.
                        lastFrame = Math.max(lastFrame, result.frame());
                    }
                    if (result.picture() != null && resets == resetsAtStart && send.test(result.picture())) {
                        ByteBuffer last = sent;
                        sent = current;
                        current = last;
                        sentSize = result.picture().size();
                        sentMaxBytes = maxBytes;
                    }
                }, Minecraft.getInstance());
        return true;
    }

    /** The next encode takes the newest frame even when it was encoded before, with every tile: a new Viewer may need them. */
    void reset() {
        lastFrame = -1;
        sentSize = null;
        resets++;
    }

    private record Result(long frame, @Nullable Picture picture) {
    }

    private Result encodeNewest(EditorSession session, @Nullable PictureSize base, PictureSize maxSize, int maxBytes) {
        int[] size = new int[2];
        long number = session.readLatestFrame((rgba, width, height) -> {
            int bytes = width * height * CHANNELS;
            frame = capacity(frame, bytes);
            MemoryUtil.memCopy(MemoryUtil.memAddress(rgba, 0), MemoryUtil.memAddress(frame), bytes);
            size[0] = width;
            size[1] = height;
        });
        if (number < 0) {
            return new Result(number, null);
        }
        PictureSize fit = PictureSize.fit(size[0], size[1], maxSize);
        if (!PictureTiles.allowed(fit, maxSize)) {
            return new Result(number, null);
        }
        int bytes = fit.width() * fit.height() * CHANNELS;
        current = capacity(current, bytes);
        if (fit.width() == size[0] && fit.height() == size[1]) {
            MemoryUtil.memCopy(MemoryUtil.memAddress(frame), MemoryUtil.memAddress(current), bytes);
        } else if (!STBImageResize.stbir_resize_uint8(frame, size[0], size[1], 0, current.duplicate().limit(bytes), fit.width(),
                fit.height(), 0, CHANNELS)) {
            throw new IllegalStateException("stb could not scale a %dx%d picture".formatted(size[0], size[1]));
        }
        int changed = fit.equals(base) ? PictureTiles.changed(sent, current, fit) : ALL_TILES;
        int cap = maxBytes / PictureTiles.COUNT;
        List<Tile> tiles = new ArrayList<>(Integer.bitCount(changed));
        int lowest = PictureQuality.START;
        for (int index = 0; index < PictureTiles.COUNT; index++) {
            if ((changed & 1 << index) == 0) {
                continue;
            }
            Rect rect = PictureTiles.rect(fit, index);
            ByteBuffer pixels = copyTile(fit, rect);
            PictureSize tileSize = new PictureSize(rect.width(), rect.height());
            int tried = qualities[index];
            byte[] jpeg = writeJpeg(pixels, tileSize, tried);
            while (jpeg.length > cap) {
                tried = PictureQuality.lower(tried);
                if (tried < 0) {
                    return new Result(number, null);
                }
                jpeg = writeJpeg(pixels, tileSize, tried);
            }
            qualities[index] = PictureQuality.next(tried, jpeg.length, cap);
            lowest = Math.min(lowest, tried);
            tiles.add(new Tile(index, jpeg));
        }
        return new Result(number, new Picture(fit, tiles, lowest));
    }

    /** One tile's rows of the scaled picture, packed, since stb writes a JPEG only from packed rows. */
    private ByteBuffer copyTile(PictureSize size, Rect rect) {
        int row = rect.width() * CHANNELS;
        tile = capacity(tile, row * rect.height());
        long from = MemoryUtil.memAddress(current) + ((long) rect.y() * size.width() + rect.x()) * CHANNELS;
        long to = MemoryUtil.memAddress(tile);
        for (int y = 0; y < rect.height(); y++) {
            MemoryUtil.memCopy(from + (long) y * size.width() * CHANNELS, to + (long) y * row, row);
        }
        return tile.duplicate().limit(row * rect.height());
    }

    private static ByteBuffer capacity(@Nullable ByteBuffer buffer, int bytes) {
        return buffer == null || buffer.capacity() < bytes ? ByteBuffer.allocateDirect(bytes) : buffer;
    }

    private static byte[] writeJpeg(ByteBuffer pixels, PictureSize size, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(WatchLimits.DEFAULT.maxBytes() / PictureTiles.COUNT);
        try (STBIWriteCallback write = STBIWriteCallback.create((context, data, length) -> {
            ByteBuffer chunk = STBIWriteCallback.getData(data, length);
            byte[] bytes = new byte[length];
            chunk.get(bytes);
            out.write(bytes, 0, length);
        })) {
            if (STBImageWrite.stbi_write_jpg_to_func(write, 0, size.width(), size.height(), CHANNELS, pixels, quality) == 0) {
                throw new IllegalStateException("stb could not write a JPEG");
            }
        }
        return out.toByteArray();
    }
}
