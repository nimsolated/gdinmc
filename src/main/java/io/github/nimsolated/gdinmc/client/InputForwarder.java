package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.nimsolated.gdinmc.protocol.DoubleClickDetector;
import io.github.nimsolated.gdinmc.protocol.GodotKeys;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.Key;
import io.github.nimsolated.gdinmc.protocol.Messages.MouseButton;
import io.github.nimsolated.gdinmc.protocol.Messages.MouseMotion;
import io.github.nimsolated.gdinmc.protocol.Messages.MouseRelative;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * A screen that gives every key, click, pointer move and wheel turn to Godot, the editor in Focus or the game while the player controls
 * it, while the world keeps running. The Release Key closes it. Each kind says where the messages go and where Godot's window shows.
 */
public abstract class InputForwarder extends Screen {

    /** GLFW's modifier bits, which the wire format uses too: Shift, Ctrl, Alt and Meta. */
    private static final int MODIFIER_BITS = 0xF;

    private final DoubleClickDetector doubleClicks = new DoubleClickDetector(SystemDoubleClick.millis());
    /** GLFW keys and Godot mouse buttons whose press Godot got, so it gets their release even if the screen closes first. */
    private final Set<Integer> heldKeys = new HashSet<>();
    private final Set<Integer> heldButtons = new HashSet<>();
    /**
     * A key press waiting for the character it types. GLFW reports the two separately, and Godot wants them in one event, as Windows
     * gives them to it. It goes out with the character, before the next input, or at the next frame.
     */
    private @Nullable Key pendingPress;
    private char pendingHighSurrogate;
    private int pointerX;
    private int pointerY;
    /** Whether Minecraft's pointer is locked because Godot captures the mouse, and where it was last, in window pixels. */
    private boolean mouseLocked;
    private int lockedX;
    private int lockedY;

    InputForwarder(Component title) {
        super(title);
    }

    /** Sends an input message to Godot. */
    abstract void send(ByteBuffer message);

    /** Whether Godot captures the mouse, as for freelook. */
    abstract boolean mouseCaptured();

    /** The shape Godot gives the pointer over its window, one of its DisplayServer.CursorShape numbers. */
    abstract int cursorShape();

    /** Whether a window pixel shows Godot's window. */
    abstract boolean onPicture(int windowX, int windowY);

    /** The pixel of Godot's window that a window pixel shows; past its edge, the nearest one. */
    abstract int[] godotPixel(int windowX, int windowY);

    /** The window pixel that shows a pixel of Godot's window. */
    abstract int[] windowPixel(int godotX, int godotY);

    /** Godot's picture is drawn elsewhere; this screen draws nothing over it. */
    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        keepUp();
    }

    /**
     * Every frame: the key press still waiting for its character, Minecraft's pointer lock following Godot's capture, and the pointer's
     * shape following Godot's while it is over the picture.
     */
    private void keepUp() {
        sendPendingPress();
        if (mouseCaptured() != mouseLocked) {
            lockMouse(mouseCaptured());
        }
        Window window = minecraft.getWindow();
        boolean overPicture = !mouseLocked
                && onPicture((int) (minecraft.mouseHandler.xpos() * window.getWidth() / window.getScreenWidth()),
                        (int) (minecraft.mouseHandler.ypos() * window.getHeight() / window.getScreenHeight()));
        EditorCursor.show(window.getWindow(), overPicture ? cursorShape() : EditorCursor.ARROW);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Every key event while this screen is open, from KeyboardHandlerMixin. */
    public void keyFromKeyboard(int glfwKey, int scancode, int action, int modifiers) {
        sendPendingPress();
        if (action == GLFW.GLFW_PRESS && KeyMappings.isReleaseKey(InputConstants.getKey(glfwKey, scancode))) {
            onClose();
            return;
        }
        int key = GodotKeys.key(glfwKey);
        if (key == GodotKeys.NONE) {
            return;
        }
        if (action == GLFW.GLFW_RELEASE) {
            // A key already down when the screen opened was pressed for Minecraft, not for Godot.
            if (heldKeys.remove(glfwKey)) {
                send(Messages.encodeKey(new Key(key, label(glfwKey), 0, GodotKeys.location(glfwKey), false, false,
                        modifiers & MODIFIER_BITS)));
            }
            return;
        }
        heldKeys.add(glfwKey);
        pendingPress = new Key(key, label(glfwKey), 0, GodotKeys.location(glfwKey), true, action == GLFW.GLFW_REPEAT,
                modifiers & MODIFIER_BITS);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (Character.isHighSurrogate(character)) {
            pendingHighSurrogate = character;
            return true;
        }
        int codePoint = Character.isLowSurrogate(character) && pendingHighSurrogate != 0
                ? Character.toCodePoint(pendingHighSurrogate, character) : character;
        pendingHighSurrogate = 0;
        Key press = pendingPress;
        pendingPress = null;
        if (press != null) {
            send(Messages.encodeKey(new Key(press.keycode(), press.label(), codePoint, press.location(), true, press.echo(),
                    press.modifiers())));
        } else {
            // A character with no key of its own, such as one from an input method.
            send(Messages.encodeKey(new Key(GodotKeys.NONE, GodotKeys.NONE, codePoint, GodotKeys.LOCATION_UNSPECIFIED, true, false,
                    modifiers & MODIFIER_BITS)));
        }
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        sendPendingPress();
        if (mouseLocked) {
            // Godot wants how far the mouse moved. The pointer it knows stays where its capture began.
            int dx = pixelX(x) - lockedX;
            int dy = pixelY(y) - lockedY;
            lockedX += dx;
            lockedY += dy;
            send(Messages.encodeMouseRelative(new MouseRelative(heldModifiers(), dx, dy)));
            return;
        }
        movePointer(x, y);
        send(Messages.encodeMouseMotion(new MouseMotion(heldModifiers(), pointerX, pointerY)));
    }

    @Override
    public boolean mouseClicked(double x, double y, int glfwButton) {
        if (KeyMappings.isReleaseKey(InputConstants.Type.MOUSE.getOrCreate(glfwButton))) {
            onClose();
            return true;
        }
        sendButton(x, y, glfwButton, true);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int glfwButton) {
        sendButton(x, y, glfwButton, false);
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int glfwButton, double dragX, double dragY) {
        // mouseMoved already sent the motion.
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        sendPendingPress();
        if (!mouseLocked && !onPicture(pixelX(x), pixelY(y))) {
            return true;
        }
        movePointer(x, y);
        turnWheel(scrollY > 0 ? GodotKeys.WHEEL_UP : GodotKeys.WHEEL_DOWN, scrollY);
        // GLFW turns Windows' horizontal wheel around, so a positive scrollX is a turn to the left.
        turnWheel(scrollX > 0 ? GodotKeys.WHEEL_LEFT : GodotKeys.WHEEL_RIGHT, scrollX);
        return true;
    }

    /** Godot would otherwise think these stay down while the player is back in the game. */
    @Override
    public void removed() {
        EditorCursor.show(minecraft.getWindow().getWindow(), EditorCursor.ARROW);
        if (mouseLocked) {
            lockMouse(false);
        }
        sendPendingPress();
        for (int glfwKey : heldKeys) {
            send(Messages.encodeKey(new Key(GodotKeys.key(glfwKey), label(glfwKey), 0, GodotKeys.location(glfwKey), false, false,
                    0)));
        }
        for (int button : heldButtons) {
            send(Messages.encodeMouseButton(new MouseButton(button, false, false, 0, pointerX, pointerY, 1f)));
        }
        heldKeys.clear();
        heldButtons.clear();
    }

    /** The key's character on the player's layout. GLFW reads the scancode only for keys it has no name for, which Godot never gets. */
    private static int label(int glfwKey) {
        return GodotKeys.label(GLFW.glfwGetKeyName(glfwKey, 0));
    }

    private void sendPendingPress() {
        if (pendingPress != null) {
            send(Messages.encodeKey(pendingPress));
            pendingPress = null;
        }
    }

    private void sendButton(double x, double y, int glfwButton, boolean pressed) {
        sendPendingPress();
        int button = GodotKeys.mouseButton(glfwButton);
        if (button == GodotKeys.NONE || (!pressed && !heldButtons.remove(button))
                || pressed && !mouseLocked && !onPicture(pixelX(x), pixelY(y))) {
            return;
        }
        movePointer(x, y);
        boolean doubleClick = pressed && doubleClicks.press(button, pointerX, pointerY, Util.getMillis());
        if (pressed) {
            heldButtons.add(button);
        }
        send(Messages.encodeMouseButton(new MouseButton(button, pressed, doubleClick, heldModifiers(), pointerX, pointerY, 1f)));
    }

    /** While the pointer is locked its position runs past the window, so buttons keep the one from before. */
    private void movePointer(double x, double y) {
        if (!mouseLocked) {
            int[] pixel = godotPixel(pixelX(x), pixelY(y));
            pointerX = pixel[0];
            pointerY = pixel[1];
        }
    }

    /**
     * Godot captures the mouse for freelook and some drags (ADR 0005). Minecraft then locks its own pointer, which hides it and keeps
     * it moving past the window's edges, and sends how far it moves.
     */
    private void lockMouse(boolean lock) {
        Window window = minecraft.getWindow();
        long handle = window.getWindow();
        mouseLocked = lock;
        if (lock) {
            GLFW.glfwSetInputMode(handle, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
            double[] x = new double[1];
            double[] y = new double[1];
            GLFW.glfwGetCursorPos(handle, x, y);
            lockedX = (int) Math.floor(x[0] * window.getWidth() / window.getScreenWidth());
            lockedY = (int) Math.floor(y[0] * window.getHeight() / window.getScreenHeight());
            return;
        }
        // GLFW puts the pointer back where the lock began. With raw motion, Godot already moved the real one where it wants it, such
        // as back to where freelook began. Without it (Minecraft's Raw Input off, or a Mac, where GLFW has none), GLFW kept the real
        // pointer at the window's centre or where the lock began, so GLFW's own spot is the right one.
        boolean rawMotion = GLFW.glfwGetInputMode(handle, GLFW.GLFW_RAW_MOUSE_MOTION) == GLFW.GLFW_TRUE;
        int[] pointer = rawMotion ? WindowStacking.pointer() : null;
        GLFW.glfwSetInputMode(handle, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        if (pointer != null) {
            // Godot's window sits exactly behind Minecraft's, so the real pointer's place in the window is a pixel of Godot's, which
            // may show somewhere else, as on the panel. GLFW counts in screen coordinates, which are points on a Mac's Retina display and pixels
            // elsewhere.
            double pixelsPerX = (double) window.getWidth() / window.getScreenWidth();
            double pixelsPerY = (double) window.getHeight() / window.getScreenHeight();
            int[] shown = windowPixel((int) Math.floor((pointer[0] - window.getX()) * pixelsPerX),
                    (int) Math.floor((pointer[1] - window.getY()) * pixelsPerY));
            GLFW.glfwSetCursorPos(handle, shown[0] / pixelsPerX, shown[1] / pixelsPerY);
        }
    }

    /** Godot takes a wheel turn as a press and a release of a wheel button, with the turn's size as the factor. */
    private void turnWheel(int button, double amount) {
        if (amount == 0) {
            return;
        }
        int modifiers = heldModifiers();
        for (boolean pressed : new boolean[] {true, false}) {
            send(Messages.encodeMouseButton(new MouseButton(button, pressed, false, modifiers, pointerX, pointerY,
                    (float) Math.abs(amount))));
        }
    }

    /** Undoes MouseHandler's scaling to GUI coordinates, giving the window pixel under the pointer. */
    private int pixelX(double guiX) {
        Window window = minecraft.getWindow();
        return (int) Math.floor(guiX * window.getWidth() / window.getGuiScaledWidth());
    }

    private int pixelY(double guiY) {
        Window window = minecraft.getWindow();
        return (int) Math.floor(guiY * window.getHeight() / window.getGuiScaledHeight());
    }

    /** Mouse events carry no modifiers in Minecraft, so they are read from the keyboard. */
    private static int heldModifiers() {
        return (hasShiftDown() ? GLFW.GLFW_MOD_SHIFT : 0) | (hasControlDown() ? GLFW.GLFW_MOD_CONTROL : 0)
                | (hasAltDown() ? GLFW.GLFW_MOD_ALT : 0);
    }
}
