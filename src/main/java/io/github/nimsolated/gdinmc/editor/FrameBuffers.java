package io.github.nimsolated.gdinmc.editor;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.Nullable;

/**
 * The newest picture a reader thread received, for the render thread: the reader fills one buffer while the other waits to be shown,
 * and the two swap when a picture is whole, so neither thread copies a picture or waits for the other for long. {@code M} says what
 * a picture is, such as its size.
 */
public final class FrameBuffers<M> {

    private final Object lock = new Object();
    private final AtomicLong received = new AtomicLong();
    /** Only the reader thread touches this. */
    private @Nullable ByteBuffer back;
    /** Guarded by {@link #lock}. */
    private @Nullable ByteBuffer front;
    private @Nullable M frontMeta;
    private boolean frontNew;

    /** Receives a picture; the buffer is only valid during the call, which holds up the next picture's arrival. */
    @FunctionalInterface
    public interface Sink<M> {
        void take(ByteBuffer picture, M meta);
    }

    /** Reader thread only: a direct buffer to read {@code bytes} into, its limit set to them. */
    ByteBuffer next(int bytes) {
        if (back == null || back.capacity() < bytes) {
            back = ByteBuffer.allocateDirect(bytes);
        }
        return back.clear().limit(bytes);
    }

    /** Reader thread only: shows the buffer {@link #next} gave, filled and flipped, as the newest picture. */
    void publish(ByteBuffer filled, M meta) {
        synchronized (lock) {
            back = front;
            front = filled;
            frontMeta = meta;
            frontNew = true;
            // Inside the lock, so readNewest's number belongs to the buffer it hands out.
            received.incrementAndGet();
        }
    }

    /** Reader thread only: counts an answer that says the newest picture still holds, which stays as it is. */
    void countRepeat() {
        received.incrementAndGet();
    }

    /**
     * Reader thread only: counts an answer that came in a slot shared on the GPU. One that {@code shows} is newer than the picture
     * waiting here, which then no longer waits.
     */
    void countSharedAnswer(boolean shows) {
        if (shows) {
            supersede();
        }
        received.incrementAndGet();
    }

    /** Reader thread only: a newer picture came another way, so the one waiting here no longer waits for {@link #takeNew}. */
    void supersede() {
        synchronized (lock) {
            frontNew = false;
        }
    }

    /** Hands the newest picture to {@code sink} if one arrived since the last call. */
    public boolean takeNew(Sink<M> sink) {
        synchronized (lock) {
            if (!frontNew || front == null || frontMeta == null) {
                return false;
            }
            sink.take(front, frontMeta);
            frontNew = false;
        }
        return true;
    }

    /**
     * Hands the newest picture to a second reader, on any thread, and returns its number, or -1 before the first. It leaves the picture
     * for {@link #takeNew}, and gives the same picture again until a newer one arrives.
     */
    public long readNewest(Sink<M> sink) {
        synchronized (lock) {
            if (front == null || frontMeta == null) {
                return -1;
            }
            sink.take(front, frontMeta);
            return received.get();
        }
    }

    public @Nullable M newestMeta() {
        synchronized (lock) {
            return frontMeta;
        }
    }

    public long received() {
        return received.get();
    }
}
