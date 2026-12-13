package io.github.nimsolated.gdinmc.protocol;

/**
 * Marks double clicks for Godot, which takes them from the system and so never sees them in injected input: the same button pressed
 * again within the system's double-click time, less than 5 pixels away, as Godot decides them itself on Linux. A third click starts
 * over.
 */
public final class DoubleClickDetector {

    /** Godot's own double-click time on Linux, for a system the mod cannot ask. */
    public static final long GODOT_MILLIS = 400;
    private static final double MAX_DISTANCE = 5;

    private final long maxMillis;

    private int lastButton = GodotKeys.NONE;
    private long lastMillis;
    private int lastX;
    private int lastY;

    public DoubleClickDetector(long maxMillis) {
        this.maxMillis = maxMillis;
    }

    /** Call on every button press; true when this press makes a double click. */
    public boolean press(int button, int x, int y, long nowMillis) {
        boolean doubleClick = button == lastButton && nowMillis - lastMillis < maxMillis
                && Math.hypot(x - lastX, y - lastY) < MAX_DISTANCE;
        if (doubleClick) {
            lastButton = GodotKeys.NONE;
        } else {
            lastButton = button;
            lastMillis = nowMillis;
            lastX = x;
            lastY = y;
        }
        return doubleClick;
    }
}
