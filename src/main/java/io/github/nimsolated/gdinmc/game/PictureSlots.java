package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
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
public final class PictureSlots {

    private final Consumer<ViewShared> giveBack;
    private @Nullable ViewShared newest;
    private volatile int newestView = -1;
    /** Render thread only: slots that left the screen, each with the sync after its last draw. */
    private final List<Leaving> leaving = new ArrayList<>();

    private record Leaving(ViewShared shared, long sync) {
    }

    /** {@code giveBack} sends the SLOT_RETURN of a picture's slot, from either thread. */
    public PictureSlots(Consumer<ViewShared> giveBack) {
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
            giveBack.accept(replaced);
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

    /** Render thread: {@code shared}'s slot left the screen, and {@code sync} signals once GL has drawn from it for the last time. */
    public void leave(ViewShared shared, long sync) {
        leaving.add(new Leaving(shared, sync));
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
        for (Leaving entry : leaving) {
            deleteSync.accept(entry.sync());
        }
        leaving.clear();
        synchronized (this) {
            newest = null;
        }
    }
}
