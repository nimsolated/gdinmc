package io.github.nimsolated.gdinmc.client;

import com.sun.jna.Function;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.mac.CoreFoundation;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * {@link WindowStacking} on macOS, not yet run on a Mac. The editor's window handle points into Godot's process, so it means nothing
 * here: the editor is known by its process instead. Only the active app's windows come in front, so Minecraft's stays in front of the
 * editor's once Minecraft is active, and nothing needs restacking.
 */
final class CocoaWindows {

    private static final NativeLibrary OBJC = NativeLibrary.getInstance("objc");
    private static final Function SEND = OBJC.getFunction("objc_msgSend");
    private static final Pointer WORKSPACE = SEND.invokePointer(new Object[] {objcClass("NSWorkspace"), selector("sharedWorkspace")});
    private static final Pointer FRONTMOST_APPLICATION = selector("frontmostApplication");
    private static final Pointer PROCESS_IDENTIFIER = selector("processIdentifier");

    private CocoaWindows() {
    }

    static void takeFocusBack(long minecraftWindow, long editorPid) {
        if (frontmostPid() == editorPid) {
            // GLFW makes Minecraft the active app, which brings its window in front of the editor's.
            GLFW.glfwFocusWindow(minecraftWindow);
        }
    }

    /** In GLFW's screen coordinates: points from the top left of the main display. */
    static @Nullable int[] pointer() {
        Pointer event = CoreGraphics.INSTANCE.CGEventCreate(null);
        if (event == null) {
            return null;
        }
        try {
            CGPoint location = CoreGraphics.INSTANCE.CGEventGetLocation(event);
            return new int[] {(int) Math.floor(location.x), (int) Math.floor(location.y)};
        } finally {
            CoreFoundation.INSTANCE.CFRelease(new CoreFoundation.CFTypeRef(event));
        }
    }

    private static long frontmostPid() {
        // AppKit hands objects back autoreleased, and Minecraft's thread has no pool of its own outside GLFW's event polling.
        Pointer pool = OBJC.getFunction("objc_autoreleasePoolPush").invokePointer(new Object[0]);
        try {
            Pointer application = SEND.invokePointer(new Object[] {WORKSPACE, FRONTMOST_APPLICATION});
            return application == null ? -1 : SEND.invokeInt(new Object[] {application, PROCESS_IDENTIFIER});
        } finally {
            OBJC.getFunction("objc_autoreleasePoolPop").invokeVoid(new Object[] {pool});
        }
    }

    private static Pointer objcClass(String name) {
        return OBJC.getFunction("objc_getClass").invokePointer(new Object[] {name});
    }

    private static Pointer selector(String name) {
        return OBJC.getFunction("sel_registerName").invokePointer(new Object[] {name});
    }

    public interface CoreGraphics extends Library {
        CoreGraphics INSTANCE = Native.load("CoreGraphics", CoreGraphics.class);

        Pointer CGEventCreate(@Nullable Pointer source);

        CGPoint.ByValue CGEventGetLocation(Pointer event);
    }

    @Structure.FieldOrder({"x", "y"})
    public static class CGPoint extends Structure {
        public double x;
        public double y;

        public static class ByValue extends CGPoint implements Structure.ByValue {
        }
    }
}
