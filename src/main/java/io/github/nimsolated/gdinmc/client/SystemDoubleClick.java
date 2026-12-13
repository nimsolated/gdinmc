package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Library;
import com.sun.jna.Native;
import io.github.nimsolated.gdinmc.protocol.DoubleClickDetector;
import net.minecraft.Util;

/** The player's double-click time, which Godot follows when it runs on its own. */
final class SystemDoubleClick {

    private static final boolean WINDOWS = Util.getPlatform() == Util.OS.WINDOWS;

    private SystemDoubleClick() {
    }

    /** Asked again for every screen, so a changed setting applies without a restart. */
    static long millis() {
        return WINDOWS ? User32Clicks.INSTANCE.GetDoubleClickTime() : DoubleClickDetector.GODOT_MILLIS;
    }

    /** JNA's own User32 has no GetDoubleClickTime. Loaded only on Windows. */
    private interface User32Clicks extends Library {
        User32Clicks INSTANCE = Native.load("user32", User32Clicks.class);

        int GetDoubleClickTime();
    }
}
