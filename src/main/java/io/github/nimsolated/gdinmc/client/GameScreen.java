package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.CanvasArea;
import io.github.nimsolated.gdinmc.protocol.Messages.CanvasShared;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.joml.Matrix4f;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;

/**
 * [P] Shows each game's 2D, its CanvasItems and UI as its root viewport draws them: over Minecraft's HUD while the scene's root is 3D,
 * or on the Editor Monitor's panel while it is a 2D or Control node. F1 hides the 2D over the screen with Minecraft's HUD. A game
 * sends only the part of its window that may hold some 2D, and says when it is as in its last picture. Over the screen it shares the
 * 2D on the GPU when it can (ADR 0009), in a pool of its own. Render thread only.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GameScreen {

    /** [P] The most pictures of a game's 2D a second: a credit goes out at most this often, and only once the last one is answered. */
    private static final long NANOS_BETWEEN_PICTURES = 1_000_000_000L / 30;
    /** [P] How often a game whose 2D stopped changing is asked: once this many answers in a row said it is as it was. */
    private static final int UNCHANGED_BEFORE_SLOWING = 3;
    private static final long NANOS_BETWEEN_UNCHANGED_PICTURES = 1_000_000_000L / 10;

    /** Per slot, the 2D of the game in it, or null. */
    private static final Canvas[] GAMES = new Canvas[GameLink.MAX_GAMES];

    private GameScreen() {
    }

    static void start(int slot, GameLink.Game game) {
        end(slot);
        GAMES[slot] = new Canvas(slot, game);
    }

    /** Frees the texture of the game in {@code slot}, at the game's ending. */
    static void end(int slot) {
        Canvas canvas = GAMES[slot];
        if (canvas != null) {
            GAMES[slot] = null;
            canvas.free();
        }
    }

    @SubscribeEvent
    public static void onShuttingDown(GameShuttingDownEvent event) {
        for (int slot = 0; slot < GAMES.length; slot++) {
            end(slot);
        }
    }

    /** For the client test run: whether the 2D of the game in {@code slot} shows over the screen. */
    static boolean showsOnScreen(int slot) {
        return GAMES[slot] != null && GAMES[slot].shows(Messages.CANVAS_SCREEN);
    }

    /** For the client test run: whether the 2D over the screen of the game in {@code slot} is a shared picture. */
    static boolean showsSharedOnScreen(int slot) {
        return showsOnScreen(slot) && GAMES[slot].shownShared != null;
    }

    /** For the client test run: the bytes of the 2D pictures of the game in {@code slot} uploaded so far. */
    static long bytesShown(int slot) {
        return GAMES[slot] == null ? 0 : GAMES[slot].bytesShown;
    }

    /** For the client test run: the shared pictures of the 2D of the game in {@code slot} shown so far. */
    static long picturesShared(int slot) {
        return GAMES[slot] == null ? 0 : GAMES[slot].share.picturesShared();
    }

    /** For the client test run: the GL objects the 2D's pool of the game in {@code slot} holds. */
    static int sharedObjects(int slot) {
        return GAMES[slot] == null ? 0 : GAMES[slot].share.objects();
    }

    /** The picture of the first game whose 2D shows on the Editor Monitor's panel, or null when none does. */
    static @Nullable EditorTexture panelPicture() {
        for (Canvas canvas : GAMES) {
            // Only the 2D over the screen is shared.
            if (canvas != null && canvas.shows(Messages.CANVAS_PANEL) && canvas.shownShared == null) {
                return canvas.texture;
            }
        }
        return null;
    }

    /** Before the world, so the Editor Monitor's panel finds this frame's picture too. */
    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        for (Canvas canvas : GAMES) {
            if (canvas != null) {
                canvas.update(minecraft);
            }
        }
    }

    /** Over Minecraft's HUD, which would otherwise cover the game's own, and under any open screen. Focus cancels the event. */
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        // The event fires with F1 too, as each of Minecraft's own layers checks it.
        if (!showsOverTheScreen(Minecraft.getInstance())) {
            return;
        }
        boolean began = false;
        GuiGraphics graphics = event.getGuiGraphics();
        for (Canvas canvas : GAMES) {
            if (canvas == null || !canvas.shows(Messages.CANVAS_SCREEN)) {
                continue;
            }
            if (!began) {
                began = true;
                graphics.flush();
                RenderSystem.enableBlend();
                // Godot draws the 2D over a clear picture, which leaves its colours multiplied by their alpha.
                RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                RenderSystem.setShader(GameRenderer::getPositionTexShader);
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            }
            var target = Minecraft.getInstance().getMainRenderTarget();
            CanvasShared shared = canvas.shownShared;
            CanvasArea head = shared != null ? shared : canvas.head;
            // The game's window has Minecraft's size, so its pixels fall on the screen's unless a resize is on its way.
            boolean linear = head.windowWidth() != target.width || head.windowHeight() != target.height;
            float right = 1f;
            float bottom = 1f;
            if (shared != null) {
                int texture = canvas.share.texture(shared.slot(), 0);
                GlStateManager._bindTexture(texture);
                int filter = linear ? GL11.GL_LINEAR : GL11.GL_NEAREST;
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
                RenderSystem.setShaderTexture(0, texture);
                // The picture fills only the top left of the slot.
                right = shared.width() / (float) canvas.share.poolWidth();
                bottom = shared.height() / (float) canvas.share.poolHeight();
            } else {
                canvas.texture.filter(linear);
                RenderSystem.setShaderTexture(0, canvas.texture.getId());
            }
            Matrix4f pose = graphics.pose().last().pose();
            float toGuiX = graphics.guiWidth() / (float) head.windowWidth();
            float toGuiY = graphics.guiHeight() / (float) head.windowHeight();
            float left = head.x() * toGuiX;
            float top = head.y() * toGuiY;
            float rightX = (head.x() + head.width()) * toGuiX;
            float bottomY = (head.y() + head.height()) * toGuiY;
            BufferBuilder quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            quad.addVertex(pose, left, top, 0).setUv(0f, 0f);
            quad.addVertex(pose, left, bottomY, 0).setUv(0f, bottom);
            quad.addVertex(pose, rightX, bottomY, 0).setUv(right, bottom);
            quad.addVertex(pose, rightX, top, 0).setUv(right, 0f);
            BufferUploader.drawWithShader(quad.buildOrThrow());
        }
        if (began) {
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static boolean showsOverTheScreen(Minecraft minecraft) {
        return !minecraft.options.hideGui && !EditorMonitor.hidesHud();
    }

    private static final class Canvas {

        private final GameLink.Game game;
        private @Nullable EditorTexture texture;
        /** Where the texture's pixels sit in the game's window. Set with the texture. */
        private @Nullable CanvasArea head;
        private final SharedPictures<CanvasShared> share;
        /** The shared picture that shows in place of the texture, or null. */
        private @Nullable CanvasShared shownShared;
        /** FRAME_CREDITs sent: the game answers each with one picture, and holds it while it has no 2D to show. */
        private long creditsSent;
        private long lastCreditNanos;
        /** The answers counted at the last update, and how many of the latest said the 2D had not changed. */
        private long answersSeen;
        private int unchangedInARow;
        private long bytesShown;
        /** The number, counted from 1, of the newest answer the texture stands for, or a lower one, as it may be newer than counted. */
        private long uploadedNumber;
        private int place = Messages.CANVAS_NONE;
        /** The picture uploaded last came after the place, so it shows what the game draws there now. */
        private boolean fresh;

        private Canvas(int slot, GameLink.Game game) {
            this.game = game;
            this.share = SharedPictures.canvas(slot);
        }

        private void update(Minecraft minecraft) {
            GameLink.View view = game.view();
            if (view == null || !view.isOpen()) {
                return;
            }
            GameLink.CanvasPlace now = view.canvasPlace();
            if (now.place() != place) {
                place = now.place();
                if (place == Messages.CANVAS_PANEL) {
                    // A 2D game shows only there, so the panel comes out wherever it was.
                    GamePlay.showMonitor();
                    if (!EditorMonitor.isOut()) {
                        EditorMonitor.show(minecraft);
                    }
                }
            }
            // Offered once the 2D first shows over the screen, the only place it is shared, and followed from then on for resizes.
            if (place == Messages.CANVAS_SCREEN || share.offered()) {
                var target = minecraft.getMainRenderTarget();
                share.follow(view.canvasShare(), target.width, target.height);
            }
            long received = view.canvas().received();
            long nanos = System.nanoTime();
            // Each picture costs the game a read of its window, so none is asked for where it would not show.
            boolean wouldShow = place == Messages.CANVAS_SCREEN ? showsOverTheScreen(minecraft)
                    : place == Messages.CANVAS_PANEL && EditorMonitor.inWorld(minecraft);
            long between = unchangedInARow >= UNCHANGED_BEFORE_SLOWING ? NANOS_BETWEEN_UNCHANGED_PICTURES : NANOS_BETWEEN_PICTURES;
            if (wouldShow && received >= creditsSent && nanos - lastCreditNanos >= between) {
                creditsSent++;
                lastCreditNanos = nanos;
                view.send(Messages.encodeFrameCredit());
            }
            // Counted before the take, as one more picture may land meanwhile and the take hand that one over.
            long counted = view.canvas().received();
            boolean taken = view.canvas().takeNew((pixels, newHead) -> {
                if (texture == null) {
                    texture = new EditorTexture();
                }
                texture.upload(pixels, newHead.width(), newHead.height());
                head = newHead;
                bytesShown += pixels.remaining();
            });
            // The view link's reader keeps one picture waiting, so a shared one taken here is the newer.
            CanvasShared shared = share.take(view.canvasShare());
            if (share.takeShownFreed()) {
                shownShared = null;
            }
            if (shared != null || taken) {
                share.show(view.canvasShare(), shared);
                shownShared = shared;
                taken = true;
            }
            unchangedInARow = taken ? 0 : unchangedInARow + (int) (counted - answersSeen);
            answersSeen = counted;
            // Every answer, a picture or one that says the 2D did not change, leaves the texture showing what the game draws.
            if (texture != null || shownShared != null) {
                uploadedNumber = counted;
            }
            fresh = uploadedNumber > now.picturesBefore();
        }

        private boolean shows(int at) {
            return place == at && fresh && (shownShared != null || texture != null && head != null);
        }

        private void free() {
            if (texture != null) {
                texture.releaseId();
            }
            GameLink.View view = game.view();
            share.free(view == null ? null : view.canvasShare());
        }
    }
}
