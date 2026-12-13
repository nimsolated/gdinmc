package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.editor.EditorSession;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Focus: the Editor Monitor's panel sits in front of the camera, and every key and the pointer go to Godot, as in the Editor Screen,
 * while the world keeps running. The pointer works on the panel where it shows on the window. The Release Key ends Focus.
 */
final class MonitorFocusScreen extends EditorScreen {

    MonitorFocusScreen(EditorSession session, EditorTexture texture) {
        super(session, texture);
    }

    /** The Editor Monitor draws the panel and asks for frames; this screen draws nothing over it. */
    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        keepUp();
    }

    /** An ended editor takes no input; the panel shows why it ended. */
    @Override
    public void tick() {
        if (session.state() == EditorSession.State.ENDED) {
            onClose();
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected int[] editorPixel(int windowX, int windowY) {
        return EditorMonitor.editorPixel(windowX, windowY);
    }

    @Override
    protected boolean onPicture(int windowX, int windowY) {
        return EditorMonitor.onPanel(windowX, windowY);
    }

    @Override
    protected int[] windowPixel(int editorX, int editorY) {
        return EditorMonitor.windowPixel(editorX, editorY);
    }
}
