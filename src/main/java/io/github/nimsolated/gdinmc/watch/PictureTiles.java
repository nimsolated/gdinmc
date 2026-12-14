package io.github.nimsolated.gdinmc.watch;

import java.nio.ByteBuffer;

/**
 * The fixed grid a picture is cut into for Viewers. Each tile is its own JPEG, so an Owner sends only the tiles that changed and a Viewer
 * draws each one where it belongs. Tiles count row by row from the top left.
 */
public final class PictureTiles {

    public static final int COLUMNS = 4;
    public static final int ROWS = 3;
    public static final int COUNT = COLUMNS * ROWS;
    private static final int CHANNELS = 4;

    /** One tile of a picture. */
    public record Tile(int index, byte[] jpeg) {
    }

    /** A tile's pixels inside its picture. */
    public record Rect(int x, int y, int width, int height) {
    }

    private PictureTiles() {
    }

    /** Where tile {@code index} lies in a picture of {@code size}. Tiles differ by at most a pixel, so odd sizes are covered exactly. */
    public static Rect rect(PictureSize size, int index) {
        int column = index % COLUMNS;
        int row = index / COLUMNS;
        int x = column * size.width() / COLUMNS;
        int y = row * size.height() / ROWS;
        return new Rect(x, y, (column + 1) * size.width() / COLUMNS - x, (row + 1) * size.height() / ROWS - y);
    }

    /** Whether a picture of this size may be shown: within {@code max}, and large enough that no tile is empty. */
    public static boolean allowed(PictureSize size, PictureSize max) {
        return size.allowed(max) && size.width() >= COLUMNS && size.height() >= ROWS;
    }

    /** The tiles whose pixels differ between two RGBA pictures of {@code size}, as bits by index. */
    public static int changed(ByteBuffer previous, ByteBuffer current, PictureSize size) {
        int stride = size.width() * CHANNELS;
        int changed = 0;
        for (int index = 0; index < COUNT; index++) {
            Rect rect = rect(size, index);
            int length = rect.width() * CHANNELS;
            for (int y = rect.y(); y < rect.y() + rect.height(); y++) {
                int start = y * stride + rect.x() * CHANNELS;
                if (previous.slice(start, length).mismatch(current.slice(start, length)) != -1) {
                    changed |= 1 << index;
                    break;
                }
            }
        }
        return changed;
    }
}
