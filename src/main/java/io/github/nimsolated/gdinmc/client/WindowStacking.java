package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinUser;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * Windows only: keeps the editor window directly behind Minecraft's (ADR 0005), so Godot's mouse capture lands at the same spot in
 * Minecraft's window. Window handles are GLFW's for Minecraft and the Bridge's HWND for the editor. Only touched on Windows, so JNA's
 * Windows classes never load elsewhere.
 */
final class WindowStacking {

    private static final int BEHIND_WITHOUT_MOVING = WinUser.SWP_NOMOVE | WinUser.SWP_NOSIZE | WinUser.SWP_NOACTIVATE;
    private static final DWORD NEXT = new DWORD(WinUser.GW_HWNDNEXT);
    /** Hidden windows to step over, such as the input method windows each program owns. Far more than a desktop has between two. */
    private static final int MOST_HIDDEN_WINDOWS = 64;

    private WindowStacking() {
    }

    /**
     * Godot's window takes focus when it starts. Windows lets Minecraft take it back because Minecraft got the last input, the key
     * that opened the editor. Focus the player gave another program stays there.
     */
    static void takeFocusBack(long minecraftWindow, long editorWindow) {
        if (hwnd(editorWindow).equals(User32.INSTANCE.GetForegroundWindow())) {
            GLFW.glfwFocusWindow(minecraftWindow);
        }
    }

    /** Called while Minecraft's window is active, so a player who switches to the editor window can still use it. */
    static void keepBehind(long minecraftWindow, long editorWindow) {
        if (!isBehind(minecraftWindow, editorWindow)) {
            User32.INSTANCE.SetWindowPos(hwnd(editorWindow), minecraft(minecraftWindow), 0, 0, 0, 0, BEHIND_WITHOUT_MOVING);
        }
    }

    /** Whether the first visible window below Minecraft's is the editor's. Windows keeps hidden windows a program owns above it. */
    static boolean isBehind(long minecraftWindow, long editorWindow) {
        HWND editor = hwnd(editorWindow);
        HWND next = User32.INSTANCE.GetWindow(minecraft(minecraftWindow), NEXT);
        for (int i = 0; i < MOST_HIDDEN_WINDOWS && next != null && !next.equals(editor) && !User32.INSTANCE.IsWindowVisible(next); i++) {
            next = User32.INSTANCE.GetWindow(next, NEXT);
        }
        return editor.equals(next);
    }

    static boolean editorHasFocus(long editorWindow) {
        return hwnd(editorWindow).equals(User32.INSTANCE.GetForegroundWindow());
    }

    /** The real pointer, in screen pixels. */
    static int[] pointer() {
        POINT pointer = new POINT();
        User32.INSTANCE.GetCursorPos(pointer);
        return new int[] {pointer.x, pointer.y};
    }

    private static HWND minecraft(long glfwWindow) {
        return hwnd(GLFWNativeWin32.glfwGetWin32Window(glfwWindow));
    }

    private static HWND hwnd(long handle) {
        return new HWND(new Pointer(handle));
    }
}
