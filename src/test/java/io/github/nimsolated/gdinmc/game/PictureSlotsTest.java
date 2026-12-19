package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PictureSlotsTest {

    private final List<Integer> returned = new ArrayList<>();
    private final PictureSlots slots = new PictureSlots(shared -> returned.add(shared.slot()));

    @Test
    void aNewerPictureSendsBackTheSlotOfOneNeverTaken() {
        slots.arrive(shared(4, 0));
        slots.arrive(shared(5, 1));
        assertEquals(List.of(0), returned);
        assertEquals(1, slots.takeNew().slot());
        assertNull(slots.takeNew());
        assertEquals(5, slots.newestView());
    }

    @Test
    void aSlotLeavingTheScreenGoesBackOnlyOnceItsSyncSignalled() {
        Set<Long> signalled = new HashSet<>();
        List<Long> deleted = new ArrayList<>();
        slots.leave(shared(4, 2), 20L);
        slots.leave(shared(5, 3), 30L);
        slots.giveBackLeft(signalled::contains, deleted::add);
        assertEquals(List.of(), returned);
        signalled.add(30L);
        slots.giveBackLeft(signalled::contains, deleted::add);
        assertEquals(List.of(3), returned);
        assertEquals(List.of(30L), deleted);
        slots.forget(deleted::add);
        assertEquals(List.of(30L, 20L), deleted);
        assertEquals(List.of(3), returned);
    }

    private static ViewShared shared(int view, int slot) {
        return new ViewShared(view, 1, slot, 64, 32, new byte[0]);
    }
}
