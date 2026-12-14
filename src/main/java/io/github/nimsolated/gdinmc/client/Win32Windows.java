package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.POINT;
import com.sun.jna.platform.win32.WinUser;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;

/** {@link WindowStacking} on Windows. Window handles are GLFW's for Minecraft and the Bridge's HWND for the editor. */
final class Win32Windows {

    private static final int RESTACK_ONLY = WinUser.SWP_NOMOVE | WinUser.SWP_NOSIZE | WinUser.SWP_NOACTIVATE;
    private static final DWORD NEXT = new DWORD(WinUser.GW_HWNDNEXT);
    /** Hidden windows to step over, such as the input method windows each program owns. Far more than a desktop has between two. */
    private static final int MOST_HIDDEN_WINDOWS = 64;
    private static final long TOPMOST = -1;
    private static final long NOT_TOPMOST = -2;

    private Win32Windows() {
    }

    /** Windows lets Minecraft take focus back because Minecraft got the last input, the key that opened the editor. */
    static void takeFocusBack(long minecraftWindow, long editorWindow) {
        if (hwnd(editorWindow).equals(User32.INSTANCE.GetForegroundWindow())) {
            GLFW.glfwFocusWindow(minecraftWindow);
        }
    }

    /** Whether the editor window had to be put back. */
    static boolean keepBehind(long minecraftWindow, long editorWindow) {
        if (isBehind(minecraftWindow, editorWindow)) {
            return false;
        }
        User32.INSTANCE.SetWindowPos(hwnd(editorWindow), minecraft(minecraftWindow), 0, 0, 0, 0, RESTACK_ONLY);
        return true;
    }

    /** Windows keeps hidden windows a program owns above it. */
    static boolean isBehind(long minecraftWindow, long editorWindow) {
        HWND editor = hwnd(editorWindow);
        HWND next = User32.INSTANCE.GetWindow(minecraft(minecraftWindow), NEXT);
        for (int i = 0; i < MOST_HIDDEN_WINDOWS && next != null && !next.equals(editor) && !User32.INSTANCE.IsWindowVisible(next); i++) {
            next = User32.INSTANCE.GetWindow(next, NEXT);
        }
        return editor.equals(next);
    }

    static void raiseForTestRun(long editorWindow) {
        // HWND_TOP leaves another program's window below the active one. Topmost and back puts it on top of the ordinary windows.
        HWND editor = hwnd(editorWindow);
        User32.INSTANCE.SetWindowPos(editor, hwnd(TOPMOST), 0, 0, 0, 0, RESTACK_ONLY);
        User32.INSTANCE.SetWindowPos(editor, hwnd(NOT_TOPMOST), 0, 0, 0, 0, RESTACK_ONLY);
    }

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
