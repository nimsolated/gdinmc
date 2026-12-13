package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GodotVersionTest {

    @Test
    void readsWhatGodotPrints() {
        assertEquals(new GodotVersion(4, 8), GodotVersion.parse("4.8.stable.official.6b1d9928d\n"));
        assertEquals(new GodotVersion(4, 10), GodotVersion.parse("Some warning\r\n4.10.1.rc2.mono.custom_build\r\n"));
        assertNull(GodotVersion.parse("Minecraft 1.21.1 is not Godot"));
    }

    @Test
    void fourEightAndNewerAreSupported() {
        assertTrue(new GodotVersion(4, 8).isSupported());
        assertTrue(new GodotVersion(4, 10).isSupported());
        assertTrue(new GodotVersion(5, 0).isSupported());
        assertFalse(new GodotVersion(4, 7).isSupported());
        assertFalse(new GodotVersion(3, 9).isSupported());
    }
}
