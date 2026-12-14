package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PictureSizeTest {

    private static final PictureSize MAX = WatchLimits.DEFAULT.maxSize();

    @Test
    void sixteenByNineFillsTheWholeSize() {
        assertEquals(new PictureSize(640, 360), PictureSize.fit(1280, 720, MAX));
        assertEquals(new PictureSize(640, 360), PictureSize.fit(1920, 1080, MAX));
    }

    @Test
    void aTallerPictureKeepsItsAspect() {
        assertEquals(new PictureSize(450, 360), PictureSize.fit(1280, 1024, MAX));
        assertEquals(new PictureSize(1, 360), PictureSize.fit(1, 10_000, MAX));
    }

    @Test
    void aSmallPictureIsNotEnlarged() {
        assertEquals(new PictureSize(320, 200), PictureSize.fit(320, 200, MAX));
    }

    @Test
    void aSmallerMaximumScalesFurther() {
        assertEquals(new PictureSize(320, 180), PictureSize.fit(1280, 720, new PictureSize(320, 180)));
        assertEquals(new PictureSize(1280, 720), PictureSize.fit(1920, 1080, WatchLimits.CEILING.maxSize()));
    }

    @Test
    void neitherSideIsZero() {
        assertEquals(new PictureSize(640, 1), PictureSize.fit(10_000, 1, MAX));
    }

    @Test
    void onlySizesInsideTheMaximumAreAllowed() {
        assertTrue(new PictureSize(640, 360).allowed(MAX));
        assertTrue(new PictureSize(1, 1).allowed(MAX));
        assertFalse(new PictureSize(641, 360).allowed(MAX));
        assertFalse(new PictureSize(640, 361).allowed(MAX));
        assertFalse(new PictureSize(0, 360).allowed(MAX));
        assertFalse(new PictureSize(20_000, 20_000).allowed(MAX));
    }
}
