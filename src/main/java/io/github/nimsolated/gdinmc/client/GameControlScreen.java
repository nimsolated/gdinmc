package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.editor.GameLink;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * [P] Controlling the game: every key, click, pointer move and wheel turn goes to the games that play, as Focus gives them to the
 * editor, while the world keeps running. The pointer falls on the game's window where its 2D shows: the whole screen for a 3D scene,
 * the Editor Monitor's panel for a 2D one. The Control the Game key opens it while a game plays, and the Release Key ends it.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GameControlScreen extends InputForwarder {

    GameControlScreen() {
        super(Component.translatable("gdinmc.control.title"));
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (KeyMappings.CONTROL_GAME.consumeClick()) {
            if (GamePlay.playing() && minecraft.screen == null) {
                minecraft.setScreen(new GameControlScreen());
            }
        }
    }

    @Override
    public void tick() {
        if (!GamePlay.playing()) {
            onClose();
        }
    }

    /** Every game takes the input, so run instances can be tested together. */
    @Override
    void send(ByteBuffer message) {
        for (int slot = 0; slot < GameLink.MAX_GAMES; slot++) {
            GameLink.View view = GamePlay.view(slot);
            if (view != null) {
                // Each send reads the buffer to its end.
                view.send(message.duplicate());
            }
        }
    }

    @Override
    boolean mouseCaptured() {
        for (int slot = 0; slot < GameLink.MAX_GAMES; slot++) {
            GameLink.View view = GamePlay.view(slot);
            if (view != null && view.mouseCaptured()) {
                return true;
            }
        }
        return false;
    }

    @Override
    int cursorShape() {
        for (int slot = 0; slot < GameLink.MAX_GAMES; slot++) {
            GameLink.View view = GamePlay.view(slot);
            if (view != null) {
                return view.cursorShape();
            }
        }
        return EditorCursor.ARROW;
    }

    /** The game's window has Minecraft's size and sits behind it, so over the screen a window pixel is the game's own. */
    @Override
    boolean onPicture(int windowX, int windowY) {
        return !onPanel() || EditorMonitor.onPanel(windowX, windowY);
    }

    @Override
    int[] godotPixel(int windowX, int windowY) {
        return onPanel() ? EditorMonitor.editorPixel(windowX, windowY) : new int[] {windowX, windowY};
    }

    @Override
    int[] windowPixel(int godotX, int godotY) {
        return onPanel() ? EditorMonitor.windowPixel(godotX, godotY) : new int[] {godotX, godotY};
    }

    private static boolean onPanel() {
        return GameScreen.panelPicture() != null;
    }
}
