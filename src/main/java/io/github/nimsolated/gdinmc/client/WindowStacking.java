package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * Keeps the editor window behind Minecraft's (ADR 0005), so Godot's mouse capture lands at the same spot in Minecraft's window, and
 * reads the real pointer. Each window system has its own class, and only the one Minecraft runs on is loaded, so JNA never loads
 * another system's libraries. Called on the render thread only.
 */
final class WindowStacking {

    private static final Logger LOGGER = LogUtils.getLogger();

    private enum WindowSystem {
        WIN32, X11, COCOA, NONE
    }

    private static final WindowSystem SYSTEM = windowSystem();

    private WindowStacking() {
    }

    /** Godot's window takes focus when it starts, and Minecraft takes it back. Focus the player gave another program stays there. */
    static void takeFocusBack(long minecraftWindow, long editorWindow, long editorPid) {
        switch (SYSTEM) {
            case WIN32 -> Win32Windows.takeFocusBack(minecraftWindow, editorWindow);
            case X11 -> X11Windows.takeFocusBack(minecraftWindow, editorWindow);
            case COCOA -> CocoaWindows.takeFocusBack(minecraftWindow, editorPid);
            case NONE -> {
            }
        }
    }

    /**
     * Keeps the first {@code count} of {@code windows}, native handles such as the editor's and the games', behind Minecraft's in
     * that order, each right behind the one before, so none of them moves while all are in place. Called while Minecraft's window is
     * active, so a player who switches to one of them can still use it.
     */
    static void keepBehind(long minecraftWindow, long[] windows, int count) {
        switch (SYSTEM) {
            case WIN32 -> Win32Windows.keepBehind(minecraftWindow, windows, count);
            case X11 -> X11Windows.keepBehind(minecraftWindow, windows, count);
            case COCOA, NONE -> {
            }
        }
    }

    /** The real pointer, in GLFW's screen coordinates, or null where it cannot be read. */
    static @Nullable int[] pointer() {
        return switch (SYSTEM) {
            case WIN32 -> Win32Windows.pointer();
            case X11 -> X11Windows.pointer();
            case COCOA -> CocoaWindows.pointer();
            case NONE -> null;
        };
    }

    private static WindowSystem windowSystem() {
        return switch (Util.getPlatform()) {
            case WINDOWS -> WindowSystem.WIN32;
            case OSX -> WindowSystem.COCOA;
            case LINUX -> {
                if (GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_X11) {
                    yield WindowSystem.X11;
                }
                LOGGER.warn("Minecraft runs on Wayland, where no program can place its window behind another's. GDinMC supports X11 and "
                        + "XWayland only, so Godot's mouse capture may move the pointer away from the editor's picture.");
                yield WindowSystem.NONE;
            }
            default -> WindowSystem.NONE;
        };
    }
}
