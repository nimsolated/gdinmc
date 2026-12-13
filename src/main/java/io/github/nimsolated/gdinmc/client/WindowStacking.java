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
    private static int restacks;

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

    /** Called while Minecraft's window is active, so a player who switches to the editor window can still use it. */
    static void keepBehind(long minecraftWindow, long editorWindow) {
        boolean restacked = switch (SYSTEM) {
            case WIN32 -> Win32Windows.keepBehind(minecraftWindow, editorWindow);
            case X11 -> X11Windows.keepBehind(minecraftWindow, editorWindow);
            case COCOA, NONE -> false;
        };
        if (restacked) {
            restacks++;
        }
    }

    /** For the client test run: how often {@link #keepBehind} put the editor window back. */
    static int restacksForTestRun() {
        return restacks;
    }

    /** For the client test run: whether the editor window is the first one below Minecraft's. True where nothing is kept. */
    static boolean isBehind(long minecraftWindow, long editorWindow) {
        return switch (SYSTEM) {
            case WIN32 -> Win32Windows.isBehind(minecraftWindow, editorWindow);
            case X11 -> X11Windows.isBehind(minecraftWindow, editorWindow);
            case COCOA, NONE -> true;
        };
    }

    /** For the client test run: puts the editor window in front of Minecraft's without taking focus. */
    static void raiseEditorForTestRun(long editorWindow) {
        switch (SYSTEM) {
            case WIN32 -> Win32Windows.raiseForTestRun(editorWindow);
            case X11 -> X11Windows.raiseForTestRun(editorWindow);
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
