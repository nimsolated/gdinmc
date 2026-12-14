package io.github.nimsolated.gdinmc.watch;

/**
 * The server owner's numbers for Watching: how near a Viewer must be, how large a picture may be and how often an Owner may send one.
 * The server's config holds them; the Owner's client learns the picture limits with each credit.
 */
public record WatchLimits(double range, PictureSize maxSize, int maxBytes, int ticksBetweenPictures) {

    /** 16 blocks, 640x360 in 32 KB, five pictures a second at most. */
    public static final WatchLimits DEFAULT = new WatchLimits(16.0, new PictureSize(640, 360), 32 * 1024, 4);
    /** 16 KB, since each of the {@link PictureTiles} carries about 600 bytes of JPEG headers whatever its pixels. */
    public static final WatchLimits FLOOR = new WatchLimits(1.0, new PictureSize(64, 36), 16 * 1024, 1);
    /** The payloads' byte cap and the size a Viewer decodes at most: no server may go above it. */
    public static final WatchLimits CEILING = new WatchLimits(64.0, new PictureSize(1280, 720), 256 * 1024, 100);

    /** Each number between {@link #FLOOR} and {@link #CEILING}. */
    public WatchLimits clamped() {
        return new WatchLimits(Math.clamp(range, FLOOR.range, CEILING.range),
                new PictureSize(Math.clamp(maxSize.width(), FLOOR.maxSize.width(), CEILING.maxSize.width()),
                        Math.clamp(maxSize.height(), FLOOR.maxSize.height(), CEILING.maxSize.height())),
                Math.clamp(maxBytes, FLOOR.maxBytes, CEILING.maxBytes),
                Math.clamp(ticksBetweenPictures, FLOOR.ticksBetweenPictures, CEILING.ticksBetweenPictures));
    }
}
