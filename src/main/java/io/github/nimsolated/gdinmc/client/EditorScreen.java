package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.Window;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The Editor Process shown over the whole window, one editor pixel to one window pixel. Pauses a singleplayer world. */
public final class EditorScreen extends Screen {

    private static final int BLACK = 0xFF000000;
    private static final int WHITE = 0xFFFFFFFF;

    private final EditorSession session;
    private final EditorTexture texture;

    EditorScreen(EditorSession session, EditorTexture texture) {
        super(Component.translatable("gdinmc.editor_screen.title"));
        this.session = session;
        this.texture = texture;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Window window = minecraft.getWindow();
        session.followWindow(new WindowRect(window.getX(), window.getY(), window.getWidth(), window.getHeight()));
        session.uploadLatestFrame(texture::upload);
        session.requestFrame();

        graphics.fill(0, 0, width, height, BLACK);
        if (texture.width() > 0) {
            // GUI coordinates are scaled; undo it so the picture lands on window pixels exactly.
            float toPixels = (float) (1.0 / window.getGuiScale());
            graphics.pose().pushPose();
            graphics.pose().scale(toPixels, toPixels, 1f);
            graphics.blit(EditorTexture.ID, 0, 0, 0f, 0f, texture.width(), texture.height(), texture.width(), texture.height());
            graphics.pose().popPose();
        } else {
            graphics.drawCenteredString(font, status(), width / 2, height / 2, WHITE);
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // render() covers the whole window, so the world's blur would only cost time.
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    private Component status() {
        return switch (session.state()) {
            case STARTING, CONNECTED -> Component.translatable("gdinmc.editor_screen.starting");
            case ENDED -> Component.translatable("gdinmc.editor_screen.ended", session.endReason());
        };
    }
}
