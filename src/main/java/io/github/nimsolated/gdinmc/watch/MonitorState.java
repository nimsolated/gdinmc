package io.github.nimsolated.gdinmc.watch;

import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;

/**
 * Where a watched Owner's Editor Monitor floats: its direction from the Owner's eyes in degrees, its width and its distance in blocks.
 * {@code focused} is true while the Owner has it in Focus.
 */
public record MonitorState(double anchorYaw, double width, double distance, boolean focused) {

    /** A monitor out of Focus. */
    public MonitorState(double anchorYaw, double width, double distance) {
        this(anchorYaw, width, distance, false);
    }

    /** Whether every value is a number. A client can send anything. */
    public boolean valid() {
        return Double.isFinite(anchorYaw) && Double.isFinite(width) && Double.isFinite(distance);
    }

    /** The width and distance held to the range GDinMC's config allows. */
    public MonitorState clamped() {
        return new MonitorState(anchorYaw, Math.clamp(width, MonitorPlacement.MIN_WIDTH, MonitorPlacement.MAX_WIDTH),
                Math.clamp(distance, MonitorPlacement.MIN_DISTANCE, MonitorPlacement.MAX_DISTANCE), focused);
    }
}
