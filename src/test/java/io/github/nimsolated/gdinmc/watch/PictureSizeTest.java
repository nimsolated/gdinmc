package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PictureSizeTest {

    @Test
    void sixteenByNineFillsTheWholeSize() {
        assertEquals(new PictureSize(640, 360), PictureSize.fit(1280, 720));
        assertEquals(new PictureSize(640, 360), PictureSize.fit(1920, 1080));
    }

    @Test
    void aTallerPictureKeepsItsAspect() {
        assertEquals(new PictureSize(450, 360), PictureSize.fit(1280, 1024));
        assertEquals(new PictureSize(1, 360), PictureSize.fit(1, 10_000));
    }

    @Test
    void aSmallPictureIsNotEnlarged() {
        assertEquals(new PictureSize(320, 200), PictureSize.fit(320, 200));
    }

    @Test
    void neitherSideIsZero() {
        assertEquals(new PictureSize(640, 1), PictureSize.fit(10_000, 1));
    }

    @Test
    void onlySizesInside640By360AreAllowed() {
        assertTrue(new PictureSize(640, 360).allowed());
        assertTrue(new PictureSize(1, 1).allowed());
        assertFalse(new PictureSize(641, 360).allowed());
        assertFalse(new PictureSize(640, 361).allowed());
        assertFalse(new PictureSize(0, 360).allowed());
        assertFalse(new PictureSize(20_000, 20_000).allowed());
    }
}
