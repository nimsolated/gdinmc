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

    /** Posted, not sent, so Minecraft does not stop while a game or the editor handles no window messages, as in a long wait. */
    private static final int RESTACK_ONLY = WinUser.SWP_NOMOVE | WinUser.SWP_NOSIZE | WinUser.SWP_NOACTIVATE | WinUser.SWP_ASYNCWINDOWPOS;
    private static final DWORD NEXT = new DWORD(WinUser.GW_HWNDNEXT);
    /** Hidden windows to step over, such as the input method windows each program owns. Far more than a desktop has between two. */
    private static final int MOST_HIDDEN_WINDOWS = 64;

    private Win32Windows() {
    }

    /** Windows lets Minecraft take focus back because Minecraft got the last input, the key that opened the editor. */
    static void takeFocusBack(long minecraftWindow, long editorWindow) {
        if (hwnd(editorWindow).equals(User32.INSTANCE.GetForegroundWindow())) {
            GLFW.glfwFocusWindow(minecraftWindow);
        }
    }

    static void keepBehind(long minecraftWindow, long[] windows, int count) {
        HWND above = minecraft(minecraftWindow);
        for (int i = 0; i < count; i++) {
            HWND below = hwnd(windows[i]);
            if (!isBehind(above, below)) {
                User32.INSTANCE.SetWindowPos(below, above, 0, 0, 0, 0, RESTACK_ONLY);
            }
            above = below;
        }
    }

    /** Windows keeps hidden windows a program owns above it. */
    private static boolean isBehind(HWND above, HWND below) {
        HWND next = User32.INSTANCE.GetWindow(above, NEXT);
        for (int i = 0; i < MOST_HIDDEN_WINDOWS && next != null && !next.equals(below) && !User32.INSTANCE.IsWindowVisible(next); i++) {
            next = User32.INSTANCE.GetWindow(next, NEXT);
        }
        return below.equals(next);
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
