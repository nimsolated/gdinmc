package io.github.nimsolated.gdinmc.watch;

/** The size of the picture Viewers get: the editor's picture scaled to fit the server's maximum, keeping its aspect. */
public record PictureSize(int width, int height) {

    /** The largest size inside {@code max} with the same aspect, never larger than the source and never 0 pixels. */
    public static PictureSize fit(int width, int height, PictureSize max) {
        double scale = Math.min(1.0, Math.min((double) max.width / width, (double) max.height / height));
        return new PictureSize(Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)));
    }

    /** Whether a picture of this size may be shown: a Viewer refuses a larger one before decoding it. */
    public boolean allowed(PictureSize max) {
        return width >= 1 && width <= max.width && height >= 1 && height <= max.height;
    }
}
