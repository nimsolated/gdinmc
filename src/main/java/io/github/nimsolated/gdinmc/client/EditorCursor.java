package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.protocol.Messages;
import org.lwjgl.glfw.GLFW;

/**
 * Minecraft's pointer in the shape Godot gives its own. GLFW's standard cursors are made the first time each is shown and kept, and
 * GLFW frees them when the game closes. Render thread only.
 */
final class EditorCursor {

    /** Godot's CURSOR_ARROW, shown as GLFW's default cursor. */
    static final int ARROW = 0;

    private static final long[] MADE = new long[Messages.MAX_CURSOR_SHAPE + 1];
    /** A system without a cursor reports an error each time GLFW is asked for it, so each is asked for once. */
    private static final boolean[] ASKED = new boolean[Messages.MAX_CURSOR_SHAPE + 1];
    private static int shown = ARROW;

    private EditorCursor() {
    }

    /** Shows one of Godot's DisplayServer.CursorShape numbers on the window. */
    static void show(long window, int godotShape) {
        if (godotShape == shown) {
            return;
        }
        shown = godotShape;
        int standard = glfwShape(godotShape);
        if (standard != 0 && !ASKED[godotShape]) {
            ASKED[godotShape] = true;
            MADE[godotShape] = GLFW.glfwCreateStandardCursor(standard);
        }
        // 0 is GLFW's default cursor, also for a shape the system lacks.
        GLFW.glfwSetCursor(window, standard == 0 ? 0 : MADE[godotShape]);
    }

    /** The shape on show, for the client test run. */
    static int shown() {
        return shown;
    }

    /** As Godot's Windows build draws its shapes. GLFW has no wait, busy or help cursor, so those stay arrows. */
    private static int glfwShape(int godotShape) {
        return switch (godotShape) {
            case 1 -> GLFW.GLFW_IBEAM_CURSOR;
            case 2 -> GLFW.GLFW_POINTING_HAND_CURSOR;
            case 3 -> GLFW.GLFW_CROSSHAIR_CURSOR;
            case 6, 13 -> GLFW.GLFW_RESIZE_ALL_CURSOR;
            case 8 -> GLFW.GLFW_NOT_ALLOWED_CURSOR;
            case 9, 14 -> GLFW.GLFW_RESIZE_NS_CURSOR;
            case 10, 15 -> GLFW.GLFW_RESIZE_EW_CURSOR;
            case 11 -> GLFW.GLFW_RESIZE_NESW_CURSOR;
            case 12 -> GLFW.GLFW_RESIZE_NWSE_CURSOR;
            default -> 0;
        };
    }
}
