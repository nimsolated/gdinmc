package io.github.nimsolated.gdinmc.watch;

/**
 * The JPEG quality of the pictures Viewers get, so each fits {@link WatchRules#MAX_PICTURE_BYTES}. At 75 every editor view
 * measured stayed under 27 KB at 640x360, and at 30 under 15 KB.
 */
public final class PictureQuality {

    public static final int START = 75;
    public static final int FLOOR = 30;
    private static final int STEP_DOWN = 15;
    private static final int STEP_UP = 5;
    /** Below this many bytes, the next picture may try a higher quality. */
    private static final int ROOM = 24 * 1024;

    private PictureQuality() {
    }

    /** The quality to try after a JPEG came out too large, or -1 when it was already at the floor. */
    public static int lower(int quality) {
        return quality <= FLOOR ? -1 : Math.max(FLOOR, quality - STEP_DOWN);
    }

    /** The quality for the next picture, after one of {@code bytes} at {@code quality}: back up toward {@link #START} while there is room. */
    public static int next(int quality, int bytes) {
        return bytes < ROOM ? Math.min(START, quality + STEP_UP) : quality;
    }
}
