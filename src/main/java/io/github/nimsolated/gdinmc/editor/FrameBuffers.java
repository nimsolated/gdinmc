package io.github.nimsolated.gdinmc.editor;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.Nullable;

/**
 * The newest picture a reader thread received, for the render thread: the reader fills one buffer while the other waits to be shown,
 * and the two swap when a picture is whole, so neither thread copies a picture or waits for the other for long. {@code M} says what
 * a picture is, such as its size.
 *
 * <p>The render thread may also lend the reader buffers of its own, such as mapped GL buffers, which the reader fills before its own.
 * A lent buffer that {@link #takeNew} handed out stays with the lender until it lends it again, and the lender takes one back for good
 * with {@link #withdraw}, which waits while the reader fills it.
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
    /** Whether {@link #takeNew} handed out {@link #front}, which for a lent buffer then belongs to the lender. */
    private boolean frontTaken;
    /** Every buffer lent and not withdrawn, by identity, as a ByteBuffer's equals compares its bytes. Guarded by {@link #lock}. */
    private final Set<ByteBuffer> lent = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Of those, the ones the reader may fill. Guarded by {@link #lock}. */
    private final ArrayDeque<ByteBuffer> free = new ArrayDeque<>();
    /** The lent buffer the reader fills now, or null. Guarded by {@link #lock}. */
    private @Nullable ByteBuffer filling;

    /** Receives a picture; the buffer is only valid during the call, which holds up the next picture's arrival. */
    @FunctionalInterface
    public interface Sink<M> {
        void take(ByteBuffer picture, M meta);
    }

    /** Reader thread only: a direct buffer to read {@code bytes} into, its limit set to them: a lent one that fits, or its own. */
    ByteBuffer next(int bytes) {
        synchronized (lock) {
            for (Iterator<ByteBuffer> buffers = free.iterator(); buffers.hasNext(); ) {
                ByteBuffer buffer = buffers.next();
                if (buffer.capacity() >= bytes) {
                    buffers.remove();
                    filling = buffer;
                    // The lent buffers stand in for the reader's own, whose memory can go.
                    back = null;
                    return buffer.clear().limit(bytes);
                }
            }
        }
        if (back == null || back.capacity() < bytes) {
            back = ByteBuffer.allocateDirect(bytes);
        }
        return back.clear().limit(bytes);
    }

    /** Reader thread only: shows the buffer {@link #next} gave, filled and flipped, as the newest picture. */
    void publish(ByteBuffer filled, M meta) {
        synchronized (lock) {
            boolean withdrawn = filled == filling && !lent.contains(filled);
            filling = null;
            if (withdrawn) {
                // Its lender took it back while the reader filled it, so the picture goes with it.
                return;
            }
            ByteBuffer old = front;
            boolean oldLent = old != null && lent.contains(old);
            back = oldLent ? null : old;
            if (oldLent && !frontTaken) {
                // Never shown, so the reader may fill it again.
                free.add(old);
            }
            front = filled;
            frontMeta = meta;
            frontNew = true;
            frontTaken = false;
            // Inside the lock, so readNewest's number belongs to the buffer it hands out.
            received.incrementAndGet();
        }
    }

    /** Reader thread only, once it reads no more: the lent buffer it was filling, if any, is free to withdraw. */
    void readerEnded() {
        synchronized (lock) {
            filling = null;
        }
    }

    /**
     * Lends the reader {@code buffer} to fill, or gives back one {@link #takeNew} handed out. The lender must not touch it until
     * {@link #takeNew} hands it out again or {@link #withdraw} takes it back.
     */
    public void lend(ByteBuffer buffer) {
        synchronized (lock) {
            if (buffer == front) {
                // Taken already, and the reader may fill it now.
                front = null;
                frontNew = false;
            }
            lent.add(buffer);
            free.add(buffer);
        }
    }

    /**
     * Takes a lent buffer back for good and returns whether the reader is done with it. While the reader still fills it, it returns
     * false, and the reader drops that picture. Once it returned true, the reader never touches the buffer again, whether it waited to
     * be shown or was handed out.
     */
    public boolean withdraw(ByteBuffer buffer) {
        synchronized (lock) {
            lent.remove(buffer);
            free.removeIf(waiting -> waiting == buffer);
            if (buffer == front) {
                front = null;
                frontNew = false;
            }
            return buffer != filling;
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

    /**
     * Hands the newest picture to {@code sink} if one arrived since the last call. A lent buffer handed out stays with its lender, which
     * must {@link #lend} it again once done with it, whether it used the picture or not.
     */
    public boolean takeNew(Sink<M> sink) {
        synchronized (lock) {
            if (!frontNew || front == null || frontMeta == null) {
                return false;
            }
            sink.take(front, frontMeta);
            frontNew = false;
            frontTaken = true;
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
