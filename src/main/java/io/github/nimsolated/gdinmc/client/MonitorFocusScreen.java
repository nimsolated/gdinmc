package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.editor.EditorSession;
import java.nio.ByteBuffer;
import net.minecraft.network.chat.Component;

/**
 * Focus: the Editor Monitor's panel sits in front of the camera, and every key, click, pointer move and wheel turn goes to Godot,
 * while the world keeps running. The pointer works on the panel where it shows on the window. The Release Key ends Focus.
 */
public final class MonitorFocusScreen extends InputForwarder {

    private final EditorSession session;

    MonitorFocusScreen(EditorSession session) {
        super(Component.translatable("gdinmc.focus.title"));
        this.session = session;
    }

    /** An ended editor takes no input; the panel shows why it ended. */
    @Override
    public void tick() {
        if (session.state() == EditorSession.State.ENDED) {
            onClose();
        }
    }

    @Override
    public void removed() {
        EditorSessions.focusClosed(session);
        super.removed();
    }

    @Override
    void send(ByteBuffer message) {
        session.send(message);
    }

    @Override
    boolean mouseCaptured() {
        return session.mouseCaptured();
    }

    @Override
    int cursorShape() {
        // Until the editor connects, its picture is a status line, not its window.
        return session.state() == EditorSession.State.CONNECTED ? session.cursorShape() : EditorCursor.ARROW;
    }

    @Override
    boolean onPicture(int windowX, int windowY) {
        return EditorMonitor.onPanel(windowX, windowY);
    }

    @Override
    int[] godotPixel(int windowX, int windowY) {
        return EditorMonitor.editorPixel(windowX, windowY);
    }

    @Override
    int[] windowPixel(int godotX, int godotY) {
        return EditorMonitor.windowPixel(godotX, godotY);
    }
}
