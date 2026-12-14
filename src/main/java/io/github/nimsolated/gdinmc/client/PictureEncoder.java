package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.watch.PictureQuality;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.stb.STBIWriteCallback;
import org.lwjgl.stb.STBImageResize;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Turns the editor's newest frame into a JPEG for Viewers, away from the render thread: copied out of the session, scaled to fit
 * the server's largest {@link PictureSize}, and written at the {@link PictureQuality} that keeps it within the server's byte limit.
 * One encode runs at a time. The buffers are the encoder's own and the garbage collector frees them with it.
 */
final class PictureEncoder {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHANNELS = 4;

    /** The last frame of this session that was encoded. Client thread only, like everything here but the work itself. */
    private @Nullable EditorSession lastSession;
    private long lastFrame = -1;
    private boolean busy;
    private int quality = PictureQuality.START;
    private boolean warned;

    /** Touched only by the one running encode. */
    private @Nullable ByteBuffer frame;
    private @Nullable ByteBuffer scaled;

    /** The picture of one encode, with the numbers the test run logs. */
    record Picture(byte[] jpeg, int width, int height, int quality, long millis) {
    }

    /**
     * Starts encoding the session's newest frame and hands the result to {@code done} on the client thread, or nothing when no quality
     * fits. False when an encode is running or the newest frame was already encoded.
     */
    boolean encode(EditorSession session, PictureSize maxSize, int maxBytes, Consumer<Picture> done) {
        long newest = session.framesReceived();
        if (busy || newest == 0 || session == lastSession && newest == lastFrame) {
            return false;
        }
        busy = true;
        // Set now, so a frame that fails to encode is not tried again every tick.
        lastSession = session;
        lastFrame = newest;
        int startQuality = quality;
        CompletableFuture.supplyAsync(() -> encodeNewest(session, startQuality, maxSize, maxBytes), Util.ioPool())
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
                    if (result.picture() != null) {
                        quality = PictureQuality.next(result.picture().quality(), result.picture().jpeg().length, maxBytes);
                        done.accept(result.picture());
                    }
                }, Minecraft.getInstance());
        return true;
    }

    /** The next encode takes the newest frame even when it was encoded before: a new Viewer may need it. */
    void reset() {
        lastFrame = -1;
    }

    private record Result(long frame, @Nullable Picture picture) {
    }

    private Result encodeNewest(EditorSession session, int startQuality, PictureSize maxSize, int maxBytes) {
        long started = System.nanoTime();
        int[] size = new int[2];
        long number = session.readLatestFrame((rgba, width, height) -> {
            int bytes = width * height * CHANNELS;
            if (frame == null || frame.capacity() < bytes) {
                frame = ByteBuffer.allocateDirect(bytes);
            }
            MemoryUtil.memCopy(MemoryUtil.memAddress(rgba, 0), MemoryUtil.memAddress(frame), bytes);
            size[0] = width;
            size[1] = height;
        });
        if (number < 0) {
            return new Result(number, null);
        }
        PictureSize fit = PictureSize.fit(size[0], size[1], maxSize);
        ByteBuffer pixels = frame.duplicate().limit(size[0] * size[1] * CHANNELS);
        if (fit.width() != size[0] || fit.height() != size[1]) {
            int bytes = fit.width() * fit.height() * CHANNELS;
            if (scaled == null || scaled.capacity() < bytes) {
                scaled = ByteBuffer.allocateDirect(bytes);
            }
            pixels = scaled.duplicate().limit(bytes);
            if (!STBImageResize.stbir_resize_uint8(frame, size[0], size[1], 0, pixels, fit.width(), fit.height(), 0, CHANNELS)) {
                throw new IllegalStateException("stb could not scale a %dx%d picture".formatted(size[0], size[1]));
            }
        }
        for (int tried = startQuality; tried > 0; tried = PictureQuality.lower(tried)) {
            byte[] jpeg = writeJpeg(pixels, fit, tried);
            if (jpeg.length <= maxBytes) {
                return new Result(number, new Picture(jpeg, fit.width(), fit.height(), tried, (System.nanoTime() - started) / 1_000_000));
            }
        }
        return new Result(number, null);
    }

    /** Package-visible for the client test run, which makes a JPEG larger than Viewers take. */
    static byte[] writeJpeg(ByteBuffer pixels, PictureSize size, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(WatchLimits.DEFAULT.maxBytes());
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
