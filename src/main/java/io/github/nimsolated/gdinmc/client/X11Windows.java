package io.github.nimsolated.gdinmc.client;

import com.sun.jna.NativeLong;
import com.sun.jna.Pointer;
import com.sun.jna.platform.unix.X11;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.NativeLongByReference;
import com.sun.jna.ptr.PointerByReference;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFWNativeX11;

/**
 * {@link WindowStacking} on X11, also through XWayland. A window manager puts each window in a frame of its own, out of reach of Xlib's
 * own stacking calls, so this asks the window manager through EWMH, the protocol its pagers use. Without a window manager it keeps
 * nothing. Window handles are X11 window ids, and the calls go through GLFW's own connection on GLFW's thread.
 */
final class X11Windows {

    private static final X11 XLIB = X11.INSTANCE;
    /** Window managers do what a pager asks, while focus stealing prevention may refuse an application. */
    private static final long FROM_A_PAGER = 2;
    private static final long ABOVE = 0;
    private static final long BELOW = 1;
    private static final long NO_WINDOW = 0;
    /** Far more windows than a desktop has, so the stacking list is never cut. */
    private static final long MOST_WINDOWS = 4096;
    private static final int SUCCESS = 0;
    private static final long[] NOTHING = new long[0];

    private static final X11.Display DISPLAY = glfwDisplay();
    private static final X11.Window ROOT = XLIB.XDefaultRootWindow(DISPLAY);
    private static final X11.Atom ACTIVE_WINDOW = XLIB.XInternAtom(DISPLAY, "_NET_ACTIVE_WINDOW", false);
    private static final X11.Atom STACKING_ORDER = XLIB.XInternAtom(DISPLAY, "_NET_CLIENT_LIST_STACKING", false);
    private static final X11.Atom RESTACK_WINDOW = XLIB.XInternAtom(DISPLAY, "_NET_RESTACK_WINDOW", false);

    private X11Windows() {
    }

    static void takeFocusBack(long minecraftWindow, long editorWindow) {
        long[] active = rootProperty(ACTIVE_WINDOW);
        if (active.length == 1 && active[0] == editorWindow) {
            askWindowManager(ACTIVE_WINDOW, minecraft(minecraftWindow), FROM_A_PAGER, 0, NO_WINDOW);
        }
    }

    /** Whether the window manager was asked to put the editor window back. */
    static boolean keepBehind(long minecraftWindow, long editorWindow) {
        long[] order = rootProperty(STACKING_ORDER);
        long minecraft = minecraft(minecraftWindow);
        // A window the window manager does not manage yet is not in its list, and without a window manager there is no list.
        if (indexOf(order, editorWindow) < 0 || indexOf(order, minecraft) < 0 || isBehind(order, minecraft, editorWindow)) {
            return false;
        }
        askWindowManager(RESTACK_WINDOW, editorWindow, FROM_A_PAGER, minecraft, BELOW);
        return true;
    }

    static boolean isBehind(long minecraftWindow, long editorWindow) {
        return isBehind(rootProperty(STACKING_ORDER), minecraft(minecraftWindow), editorWindow);
    }

    static void raiseForTestRun(long editorWindow) {
        // No sibling: the top of the stack.
        askWindowManager(RESTACK_WINDOW, editorWindow, FROM_A_PAGER, NO_WINDOW, ABOVE);
    }

    static @Nullable int[] pointer() {
        IntByReference x = new IntByReference();
        IntByReference y = new IntByReference();
        if (!XLIB.XQueryPointer(DISPLAY, ROOT, new X11.WindowByReference(), new X11.WindowByReference(), x, y, new IntByReference(),
                new IntByReference(), new IntByReference())) {
            // The pointer is on another screen of the display.
            return null;
        }
        return new int[] {x.getValue(), y.getValue()};
    }

    /** The window manager lists its windows from the bottom up. */
    private static boolean isBehind(long[] order, long minecraft, long editor) {
        int index = indexOf(order, minecraft);
        return index > 0 && order[index - 1] == editor;
    }

    private static int indexOf(long[] windows, long window) {
        for (int i = 0; i < windows.length; i++) {
            if (windows[i] == window) {
                return i;
            }
        }
        return -1;
    }

    /** A list of windows the window manager keeps on the root window, empty when it keeps none. */
    private static long[] rootProperty(X11.Atom name) {
        IntByReference format = new IntByReference();
        NativeLongByReference count = new NativeLongByReference();
        PointerByReference items = new PointerByReference();
        int result = XLIB.XGetWindowProperty(DISPLAY, ROOT, name, new NativeLong(0), new NativeLong(MOST_WINDOWS), false, X11.XA_WINDOW,
                new X11.AtomByReference(), format, count, new NativeLongByReference(), items);
        Pointer values = items.getValue();
        if (values == null) {
            return NOTHING;
        }
        try {
            if (result != SUCCESS || format.getValue() != 32) {
                return NOTHING;
            }
            // Xlib hands 32-bit items over as C longs.
            long[] windows = new long[(int) count.getValue().longValue()];
            for (int i = 0; i < windows.length; i++) {
                windows[i] = values.getNativeLong((long) i * NativeLong.SIZE).longValue();
            }
            return windows;
        } finally {
            XLIB.XFree(values);
        }
    }

    /** An EWMH request: a client message to the root window, which the window manager reads. */
    private static void askWindowManager(X11.Atom request, long window, long... values) {
        X11.XEvent event = new X11.XEvent();
        X11.XClientMessageEvent message = event.xclient;
        message.type = X11.ClientMessage;
        message.serial = new NativeLong(0);
        message.send_event = 1;
        message.display = DISPLAY;
        message.window = new X11.Window(window);
        message.message_type = request;
        message.format = 32;
        message.data.setType(NativeLong[].class);
        for (int i = 0; i < message.data.l.length; i++) {
            message.data.l[i] = new NativeLong(i < values.length ? values[i] : 0);
        }
        event.setType(X11.XClientMessageEvent.class);
        XLIB.XSendEvent(DISPLAY, ROOT, 0, new NativeLong(X11.SubstructureRedirectMask | X11.SubstructureNotifyMask), event);
        XLIB.XFlush(DISPLAY);
    }

    private static long minecraft(long glfwWindow) {
        return GLFWNativeX11.glfwGetX11Window(glfwWindow);
    }

    private static X11.Display glfwDisplay() {
        X11.Display display = new X11.Display();
        display.setPointer(new Pointer(GLFWNativeX11.glfwGetX11Display()));
        return display;
    }
}
