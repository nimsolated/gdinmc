package io.github.nimsolated.gdinmc.protocol;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DoubleClickDetectorTest {

    private final DoubleClickDetector detector = new DoubleClickDetector(DoubleClickDetector.GODOT_MILLIS);

    @Test
    void theSameButtonSoonAndCloseIsADoubleClick() {
        assertFalse(detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_000));
        assertTrue(detector.press(GodotKeys.MOUSE_LEFT, 103, 103, 1_399));
    }

    @Test
    void aThirdClickStartsOver() {
        detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_000);
        detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_100);
        assertFalse(detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_200));
        assertTrue(detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_300));
    }

    @Test
    void aSlowerSystemSettingMakesALaterPressADoubleClick() {
        DoubleClickDetector slower = new DoubleClickDetector(900);
        slower.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_000);
        assertTrue(slower.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_850));
    }

    @Test
    void tooLateTooFarOrAnotherButtonIsNot() {
        detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_000);
        assertFalse(detector.press(GodotKeys.MOUSE_LEFT, 100, 100, 1_400), "400 ms later");
        assertFalse(detector.press(GodotKeys.MOUSE_LEFT, 104, 103, 1_500), "5 pixels away");
        assertFalse(detector.press(GodotKeys.MOUSE_RIGHT, 104, 103, 1_600), "another button");
    }
}
