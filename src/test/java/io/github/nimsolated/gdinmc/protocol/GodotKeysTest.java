package io.github.nimsolated.gdinmc.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.glfw.GLFW.*;

import org.junit.jupiter.api.Test;

/** The expected values are Godot 4.8's own, from core/os/keyboard.h and the KEY_* constants in GDScript. */
class GodotKeysTest {

    @Test
    void charactersKeepTheirUsCharacter() {
        assertEquals('A', GodotKeys.key(GLFW_KEY_A));
        assertEquals('0', GodotKeys.key(GLFW_KEY_0));
        assertEquals(' ', GodotKeys.key(GLFW_KEY_SPACE));
        assertEquals('[', GodotKeys.key(GLFW_KEY_LEFT_BRACKET));
        assertEquals('`', GodotKeys.key(GLFW_KEY_GRAVE_ACCENT));
    }

    @Test
    void theLabelIsTheLayoutsCharacterInUpperCase() {
        assertEquals('Z', GodotKeys.label("z"));
        assertEquals('&', GodotKeys.label("&"));
        assertEquals('\u042F', GodotKeys.label("\u044F")); // Cyrillic ya
        assertEquals(0x1F600, GodotKeys.label("\uD83D\uDE00"));
        assertEquals(GodotKeys.NONE, GodotKeys.label(null));
        assertEquals(GodotKeys.NONE, GodotKeys.label(""));
        assertEquals(GodotKeys.NONE, GodotKeys.label("\u007F"));
    }

    @Test
    void otherKeysGetGodotsSpecialValues() {
        assertEquals(4194305, GodotKeys.key(GLFW_KEY_ESCAPE)); // KEY_ESCAPE
        assertEquals(4194309, GodotKeys.key(GLFW_KEY_ENTER)); // KEY_ENTER
        assertEquals(4194333, GodotKeys.key(GLFW_KEY_F2)); // KEY_F2
        assertEquals(4194356, GodotKeys.key(GLFW_KEY_F25)); // KEY_F25
        assertEquals(4194319, GodotKeys.key(GLFW_KEY_LEFT)); // KEY_LEFT
        assertEquals(4194443, GodotKeys.key(GLFW_KEY_KP_5)); // KEY_KP_5
        assertEquals(4194436, GodotKeys.key(GLFW_KEY_KP_DECIMAL)); // KEY_KP_PERIOD
    }

    @Test
    void bothSidesOfAModifierAreOneKeyAtTwoLocations() {
        assertEquals(4194326, GodotKeys.key(GLFW_KEY_LEFT_CONTROL)); // KEY_CTRL
        assertEquals(4194326, GodotKeys.key(GLFW_KEY_RIGHT_CONTROL));
        assertEquals(GodotKeys.LOCATION_LEFT, GodotKeys.location(GLFW_KEY_LEFT_CONTROL));
        assertEquals(GodotKeys.LOCATION_RIGHT, GodotKeys.location(GLFW_KEY_RIGHT_CONTROL));
        assertEquals(GodotKeys.LOCATION_UNSPECIFIED, GodotKeys.location(GLFW_KEY_A));
    }

    @Test
    void keysGodotHasNoValueForAreNone() {
        assertEquals(GodotKeys.NONE, GodotKeys.key(GLFW_KEY_UNKNOWN));
        assertEquals(GodotKeys.NONE, GodotKeys.key(GLFW_KEY_WORLD_1));
        assertEquals(GodotKeys.NONE, GodotKeys.key(GLFW_KEY_KP_EQUAL));
    }

    @Test
    void mouseButtons() {
        assertEquals(1, GodotKeys.mouseButton(GLFW_MOUSE_BUTTON_LEFT)); // MOUSE_BUTTON_LEFT
        assertEquals(2, GodotKeys.mouseButton(GLFW_MOUSE_BUTTON_RIGHT)); // MOUSE_BUTTON_RIGHT
        assertEquals(3, GodotKeys.mouseButton(GLFW_MOUSE_BUTTON_MIDDLE)); // MOUSE_BUTTON_MIDDLE
        assertEquals(8, GodotKeys.mouseButton(GLFW_MOUSE_BUTTON_4)); // MOUSE_BUTTON_XBUTTON1
        assertEquals(GodotKeys.NONE, GodotKeys.mouseButton(GLFW_MOUSE_BUTTON_8));
    }
}
