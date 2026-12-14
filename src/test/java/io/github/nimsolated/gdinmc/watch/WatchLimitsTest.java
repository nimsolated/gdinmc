package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WatchLimitsTest {

    @Test
    void theDefaultIsInsideTheBounds() {
        assertEquals(WatchLimits.DEFAULT, WatchLimits.DEFAULT.clamped());
    }

    @Test
    void eachNumberIsClampedOnItsOwn() {
        assertEquals(WatchLimits.CEILING, new WatchLimits(1000.0, new PictureSize(10_000, 10_000), Integer.MAX_VALUE, 1000).clamped());
        assertEquals(WatchLimits.FLOOR, new WatchLimits(0.0, new PictureSize(0, -5), 0, 0).clamped());
        assertEquals(new WatchLimits(16.0, new PictureSize(1280, 36), 20 * 1024, 100),
                new WatchLimits(16.0, new PictureSize(5000, 1), 20 * 1024, 200).clamped());
    }
}
