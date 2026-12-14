package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.watch.PictureTiles.Rect;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

class PictureTilesTest {

    @Test
    void theTilesOfAnOddSizeCoverEveryPixelOnce() {
        PictureSize size = new PictureSize(641, 359);
        int[] covered = new int[size.width() * size.height()];
        for (int index = 0; index < PictureTiles.COUNT; index++) {
            Rect rect = PictureTiles.rect(size, index);
            assertTrue(rect.width() >= 641 / 4 && rect.height() >= 359 / 3, "tile " + index + " is " + rect);
            for (int y = rect.y(); y < rect.y() + rect.height(); y++) {
                for (int x = rect.x(); x < rect.x() + rect.width(); x++) {
                    covered[y * size.width() + x]++;
                }
            }
        }
        for (int pixel : covered) {
            assertEquals(1, pixel);
        }
    }

    @Test
    void tilesCountRowByRowFromTheTopLeft() {
        PictureSize size = new PictureSize(640, 360);
        assertEquals(new Rect(0, 0, 160, 120), PictureTiles.rect(size, 0));
        assertEquals(new Rect(480, 0, 160, 120), PictureTiles.rect(size, 3));
        assertEquals(new Rect(0, 120, 160, 120), PictureTiles.rect(size, 4));
        assertEquals(new Rect(480, 240, 160, 120), PictureTiles.rect(size, 11));
    }

    @Test
    void aPictureTooSmallForTheGridIsNotAllowed() {
        PictureSize max = WatchLimits.CEILING.maxSize();
        assertTrue(PictureTiles.allowed(new PictureSize(4, 3), max));
        assertFalse(PictureTiles.allowed(new PictureSize(3, 3), max));
        assertFalse(PictureTiles.allowed(new PictureSize(4, 2), max));
        assertFalse(PictureTiles.allowed(new PictureSize(1281, 720), max));
    }

    @Test
    void oneChangedPixelMarksOnlyItsTile() {
        PictureSize size = new PictureSize(641, 359);
        ByteBuffer previous = ByteBuffer.allocateDirect(size.width() * size.height() * 4);
        ByteBuffer current = ByteBuffer.allocateDirect(previous.capacity());
        assertEquals(0, PictureTiles.changed(previous, current, size));
        Rect tile = PictureTiles.rect(size, 6);
        int lastPixel = (tile.y() + tile.height() - 1) * size.width() + tile.x() + tile.width() - 1;
        current.put(lastPixel * 4 + 2, (byte) 1);
        assertEquals(1 << 6, PictureTiles.changed(previous, current, size));
        current.put(0, (byte) 1);
        assertEquals(1 << 6 | 1, PictureTiles.changed(previous, current, size));
    }
}
