package io.github.nimsolated.gdinmc.watch;

/** The size of the picture Viewers get: the editor's picture scaled to fit 640x360, keeping its aspect. */
public record PictureSize(int width, int height) {

    public static final int MAX_WIDTH = 640;
    public static final int MAX_HEIGHT = 360;

    /** The largest size inside 640x360 with the same aspect, never larger than the source and never 0 pixels. */
    public static PictureSize fit(int width, int height) {
        double scale = Math.min(1.0, Math.min((double) MAX_WIDTH / width, (double) MAX_HEIGHT / height));
        return new PictureSize(Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)));
    }

    /** Whether a picture of this size may be shown: a Viewer refuses a larger one before decoding it. */
    public boolean allowed() {
        return width >= 1 && width <= MAX_WIDTH && height >= 1 && height <= MAX_HEIGHT;
    }
}
