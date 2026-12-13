package io.github.nimsolated.gdinmc.protocol;

/**
 * Marks double clicks for Godot, which takes them from the system and so never sees them in injected input. The rule is Godot's own
 * from Linux, where it decides them itself: the same button pressed again within 400 ms, less than 5 pixels away. A third click starts
 * over.
 * shortcut: the player's Windows double-click time is ignored; read it with GetDoubleClickTime if that is ever missed.
 */
public final class DoubleClickDetector {

    private static final long MAX_MILLIS = 400;
    private static final double MAX_DISTANCE = 5;

    private int lastButton = GodotKeys.NONE;
    private long lastMillis;
    private int lastX;
    private int lastY;

    /** Call on every button press; true when this press makes a double click. */
    public boolean press(int button, int x, int y, long nowMillis) {
        boolean doubleClick = button == lastButton && nowMillis - lastMillis < MAX_MILLIS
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
