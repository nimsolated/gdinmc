package io.github.nimsolated.gdinmc.monitor;

/**
 * Where the Editor Monitor floats around the player: a fixed distance away at eye height, in the direction of its anchor yaw. The
 * anchor stays put while the player looks around it, and swings back in front once the player turns too far away (ADR 0004).
 *
 * <p>Yaw is in degrees, as Minecraft gives it: 0 faces south (+Z), 90 faces west (-X), and it is not wrapped, so a player who spun
 * twice has a yaw past 720.
 */
public final class MonitorPlacement {

    /** From the player's eyes to the panel's centre, in blocks, unless the player set another in GDinMC's config. */
    public static final double DEFAULT_DISTANCE = 2.0;
    /**
     * The panel's width in blocks, unless the player set another in GDinMC's config. At {@link #DEFAULT_DISTANCE}, about half the
     * view's width at Minecraft's default field of view.
     */
    public static final double DEFAULT_WIDTH = 2.5;
    /** The widths and distances GDinMC's config allows, and the server holds other players' monitors to. */
    public static final double MIN_WIDTH = 0.5;
    public static final double MAX_WIDTH = 8.0;
    /** Closer than a block, the panel would sit inside the player in third person. */
    public static final double MIN_DISTANCE = 1.0;
    public static final double MAX_DISTANCE = 8.0;
    /** How far the player may look away, in degrees, before the panel swings back in front. */
    public static final double FOLLOW_ANGLE = 60.0;
    /** The share of the remaining angle the swing covers each tick, so it ends in about a third of a second. */
    public static final double SWING_RATE = 0.45;
    /** Closer than this, in degrees, the swing snaps to the player's yaw and ends. */
    public static final double SWING_END = 1.0;
    /**
     * The largest share of the view's width a panel at rest may cover and still get half-size pictures. Up to a little over half,
     * a half-size picture has about as many pixels as the panel covers on screen.
     */
    public static final double HALF_SIZE_SHARE = 0.55;

    private double anchorYaw;
    private double previousAnchorYaw;
    private boolean swinging;

    /** Puts the panel straight in front of a player looking at {@code yaw}. */
    public void reset(double yaw) {
        anchorYaw = yaw;
        previousAnchorYaw = yaw;
        swinging = false;
    }

    /** Once a game tick. */
    public void tick(double playerYaw) {
        previousAnchorYaw = anchorYaw;
        double away = wrapDegrees(playerYaw - anchorYaw);
        if (!swinging && Math.abs(away) <= FOLLOW_ANGLE) {
            return;
        }
        swinging = true;
        if (Math.abs(away) < SWING_END) {
            anchorYaw = playerYaw;
            swinging = false;
        } else {
            anchorYaw += away * SWING_RATE;
        }
    }

    public double anchorYaw() {
        return anchorYaw;
    }

    /** The anchor yaw between the last two ticks, for drawing. */
    public double anchorYaw(float partialTick) {
        return previousAnchorYaw + (anchorYaw - previousAnchorYaw) * partialTick;
    }

    public boolean swinging() {
        return swinging;
    }

    /**
     * Whether a panel at rest needs full-size pictures (1) or does as well with half-size ones (2): half size while it covers at
     * most {@link #HALF_SIZE_SHARE} of the view's width.
     *
     * @param tanHalfViewWidth the tangent of half the view's horizontal angle
     */
    public static int pictureDivisor(double width, double distance, double tanHalfViewWidth) {
        double share = width / (2 * distance * tanHalfViewWidth);
        return share <= HALF_SIZE_SHARE ? 2 : 1;
    }

    /** An angle in degrees, brought into [-180, 180). */
    public static double wrapDegrees(double degrees) {
        double wrapped = degrees % 360.0;
        if (wrapped >= 180.0) {
            wrapped -= 360.0;
        } else if (wrapped < -180.0) {
            wrapped += 360.0;
        }
        return wrapped;
    }
}
