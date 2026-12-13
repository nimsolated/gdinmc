package io.github.nimsolated.gdinmc.protocol;

import static org.lwjgl.glfw.GLFW.*;

/**
 * GLFW's keys and mouse buttons as Godot's {@code Key}, {@code KeyLocation} and {@code MouseButton} values.
 *
 * <p>GLFW names a key by where it sits on a US keyboard. The key's character on the player's layout goes with it as a label, and
 * the Bridge works Godot's keycode out of both.
 */
public final class GodotKeys {

    /** Godot's {@code KEY_NONE} and {@code MOUSE_BUTTON_NONE}: GDinMC does not send it. */
    public static final int NONE = 0;
    public static final int LOCATION_UNSPECIFIED = 0;
    public static final int LOCATION_LEFT = 1;
    public static final int LOCATION_RIGHT = 2;

    public static final int MOUSE_LEFT = 1;
    public static final int MOUSE_RIGHT = 2;
    public static final int MOUSE_MIDDLE = 3;
    public static final int WHEEL_UP = 4;
    public static final int WHEEL_DOWN = 5;
    public static final int WHEEL_LEFT = 6;
    public static final int WHEEL_RIGHT = 7;
    public static final int MOUSE_BACK = 8;
    public static final int MOUSE_FORWARD = 9;

    /** Godot sets this bit on every key that is not a character. */
    private static final int SPECIAL = 1 << 22;

    private GodotKeys() {
    }

    public static int key(int glfwKey) {
        if (glfwKey >= GLFW_KEY_SPACE && glfwKey <= GLFW_KEY_GRAVE_ACCENT) {
            // GLFW numbers these keys by their US character, as Godot does: A is 65, [ is 91.
            return glfwKey;
        }
        if (glfwKey >= GLFW_KEY_F1 && glfwKey <= GLFW_KEY_F25) {
            return SPECIAL | (0x1C + glfwKey - GLFW_KEY_F1);
        }
        if (glfwKey >= GLFW_KEY_KP_0 && glfwKey <= GLFW_KEY_KP_9) {
            return SPECIAL | (0x86 + glfwKey - GLFW_KEY_KP_0);
        }
        return switch (glfwKey) {
            case GLFW_KEY_ESCAPE -> SPECIAL | 0x01;
            case GLFW_KEY_TAB -> SPECIAL | 0x02;
            case GLFW_KEY_BACKSPACE -> SPECIAL | 0x04;
            case GLFW_KEY_ENTER -> SPECIAL | 0x05;
            case GLFW_KEY_KP_ENTER -> SPECIAL | 0x06;
            case GLFW_KEY_INSERT -> SPECIAL | 0x07;
            case GLFW_KEY_DELETE -> SPECIAL | 0x08;
            case GLFW_KEY_PAUSE -> SPECIAL | 0x09;
            case GLFW_KEY_PRINT_SCREEN -> SPECIAL | 0x0A;
            case GLFW_KEY_HOME -> SPECIAL | 0x0D;
            case GLFW_KEY_END -> SPECIAL | 0x0E;
            case GLFW_KEY_LEFT -> SPECIAL | 0x0F;
            case GLFW_KEY_UP -> SPECIAL | 0x10;
            case GLFW_KEY_RIGHT -> SPECIAL | 0x11;
            case GLFW_KEY_DOWN -> SPECIAL | 0x12;
            case GLFW_KEY_PAGE_UP -> SPECIAL | 0x13;
            case GLFW_KEY_PAGE_DOWN -> SPECIAL | 0x14;
            case GLFW_KEY_LEFT_SHIFT, GLFW_KEY_RIGHT_SHIFT -> SPECIAL | 0x15;
            case GLFW_KEY_LEFT_CONTROL, GLFW_KEY_RIGHT_CONTROL -> SPECIAL | 0x16;
            case GLFW_KEY_LEFT_SUPER, GLFW_KEY_RIGHT_SUPER -> SPECIAL | 0x17;
            case GLFW_KEY_LEFT_ALT, GLFW_KEY_RIGHT_ALT -> SPECIAL | 0x18;
            case GLFW_KEY_CAPS_LOCK -> SPECIAL | 0x19;
            case GLFW_KEY_NUM_LOCK -> SPECIAL | 0x1A;
            case GLFW_KEY_SCROLL_LOCK -> SPECIAL | 0x1B;
            case GLFW_KEY_MENU -> SPECIAL | 0x42;
            case GLFW_KEY_KP_MULTIPLY -> SPECIAL | 0x81;
            case GLFW_KEY_KP_DIVIDE -> SPECIAL | 0x82;
            case GLFW_KEY_KP_SUBTRACT -> SPECIAL | 0x83;
            case GLFW_KEY_KP_DECIMAL -> SPECIAL | 0x84;
            case GLFW_KEY_KP_ADD -> SPECIAL | 0x85;
            default -> NONE;
        };
    }

    /**
     * Godot's {@code key_label} from the key's character on the player's layout, as {@code glfwGetKeyName} gives it: the first
     * character in upper case, as Godot's own {@code fix_key_label} makes it, or {@link #NONE} for a key without one.
     */
    public static int label(String keyName) {
        if (keyName == null || keyName.isEmpty()) {
            return NONE;
        }
        int character = keyName.codePointAt(0);
        return character >= ' ' && character != 0x7F ? Character.toUpperCase(character) : NONE;
    }

    public static int location(int glfwKey) {
        return switch (glfwKey) {
            case GLFW_KEY_LEFT_SHIFT, GLFW_KEY_LEFT_CONTROL, GLFW_KEY_LEFT_ALT, GLFW_KEY_LEFT_SUPER -> LOCATION_LEFT;
            case GLFW_KEY_RIGHT_SHIFT, GLFW_KEY_RIGHT_CONTROL, GLFW_KEY_RIGHT_ALT, GLFW_KEY_RIGHT_SUPER -> LOCATION_RIGHT;
            default -> LOCATION_UNSPECIFIED;
        };
    }

    public static int mouseButton(int glfwButton) {
        return switch (glfwButton) {
            case GLFW_MOUSE_BUTTON_LEFT -> MOUSE_LEFT;
            case GLFW_MOUSE_BUTTON_RIGHT -> MOUSE_RIGHT;
            case GLFW_MOUSE_BUTTON_MIDDLE -> MOUSE_MIDDLE;
            case GLFW_MOUSE_BUTTON_4 -> MOUSE_BACK;
            case GLFW_MOUSE_BUTTON_5 -> MOUSE_FORWARD;
            default -> NONE;
        };
    }
}
