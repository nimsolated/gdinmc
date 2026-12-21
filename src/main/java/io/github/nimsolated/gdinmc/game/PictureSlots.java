package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.Shared;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import org.jetbrains.annotations.Nullable;

/**
 * [P] The mod's side of a game's shared slots: the newest picture wins, a slot whose picture never shows goes back at once, and a slot
 * that leaves the screen goes back once a GL sync made after its last draw has signalled. The view link's reader fills it, and the
 * render thread reads it.
 */
public final class PictureSlots<T extends Shared> {

    private final Consumer<T> giveBack;
    private @Nullable T newest;
    /** Render thread only: slots that left the screen, each with the sync after its last draw. */
    private final List<Leaving<T>> leaving = new ArrayList<>();

    private record Leaving<T>(T shared, long sync) {
    }

    /** {@code giveBack} sends the SLOT_RETURN of a picture's slot, from either thread. */
    public PictureSlots(Consumer<T> giveBack) {
        this.giveBack = giveBack;
    }

    /** Reader thread: a newer picture replaces one the render thread has not taken, whose slot goes back. */
    public void arrive(T shared) {
        T replaced;
        synchronized (this) {
            replaced = newest;
            newest = shared;
        }
        if (replaced != null) {
            giveBack.accept(replaced);
        }
    }

    /**
     * Reader thread: gives back the waiting picture, as a newer one came another way. Not a pool's first, which carries the digest and
     * only proves the pool.
     */
    public void giveBackWaiting() {
        T waiting;
        synchronized (this) {
            waiting = newest;
            if (waiting == null || waiting.digest().length > 0) {
                return;
            }
            newest = null;
        }
        giveBack.accept(waiting);
    }

    /** The newest picture since the last call, or null. */
    public synchronized @Nullable T takeNew() {
        T taken = newest;
        newest = null;
        return taken;
    }

    /** Render thread: {@code shared}'s slot left the screen, and {@code sync} signals once GL has drawn from it for the last time. */
    public void leave(T shared, long sync) {
        leaving.add(new Leaving<>(shared, sync));
    }

    /** Render thread: gives back each slot whose sync has signalled, and deletes the sync. */
    public void giveBackLeft(LongPredicate signalled, LongConsumer deleteSync) {
        leaving.removeIf(entry -> {
            if (!signalled.test(entry.sync())) {
                return false;
            }
            deleteSync.accept(entry.sync());
            giveBack.accept(entry.shared());
            return true;
        });
    }

    /** Render thread: deletes every sync still waiting, when the pool goes. Its slots go nowhere. */
    public void forget(LongConsumer deleteSync) {
        for (Leaving<T> entry : leaving) {
            deleteSync.accept(entry.sync());
        }
        leaving.clear();
        synchronized (this) {
            newest = null;
        }
    }
}
