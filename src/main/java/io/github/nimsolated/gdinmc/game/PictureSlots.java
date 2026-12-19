package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import org.jetbrains.annotations.Nullable;

/**
 * [P] The mod's side of a game's shared slots: the newest picture wins, a slot whose picture never shows goes back at once, and a slot
 * that leaves the screen goes back once a GL sync made after its last draw has signalled. The view link's reader fills it, and the
 * render thread reads it.
 */
public final class PictureSlots {

    private final IntConsumer giveBack;
    private @Nullable ViewShared newest;
    private volatile int newestView = -1;
    /** Render thread only: slots that left the screen, each with the sync after its last draw. */
    private final List<long[]> leaving = new ArrayList<>();

    /** {@code giveBack} sends a slot's SLOT_RETURN, from either thread. */
    public PictureSlots(IntConsumer giveBack) {
        this.giveBack = giveBack;
    }

    /** Reader thread: a newer picture replaces one the render thread has not taken, whose slot goes back. */
    public void arrive(ViewShared shared) {
        ViewShared replaced;
        synchronized (this) {
            replaced = newest;
            newest = shared;
        }
        newestView = Math.max(newestView, shared.view());
        if (replaced != null) {
            giveBack.accept(replaced.slot());
        }
    }

    /** The newest VIEW a shared picture answered, or -1. */
    public int newestView() {
        return newestView;
    }

    /** The newest picture since the last call, or null. */
    public synchronized @Nullable ViewShared takeNew() {
        ViewShared taken = newest;
        newest = null;
        return taken;
    }

    /** Render thread: {@code slot} left the screen, and {@code sync} signals once GL has drawn from it for the last time. */
    public void leave(int slot, long sync) {
        leaving.add(new long[] {slot, sync});
    }

    /** Render thread: gives back each slot whose sync has signalled, and deletes the sync. */
    public void giveBackLeft(LongPredicate signalled, LongConsumer deleteSync) {
        leaving.removeIf(entry -> {
            if (!signalled.test(entry[1])) {
                return false;
            }
            deleteSync.accept(entry[1]);
            giveBack.accept((int) entry[0]);
            return true;
        });
    }

    /** Render thread: deletes every sync still waiting, when the pool goes. Its slots go nowhere. */
    public void forget(LongConsumer deleteSync) {
        for (long[] entry : leaving) {
            deleteSync.accept(entry[1]);
        }
        leaving.clear();
        synchronized (this) {
            newest = null;
        }
    }
}
