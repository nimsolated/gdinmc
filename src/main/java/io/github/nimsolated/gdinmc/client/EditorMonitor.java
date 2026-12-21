package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel.Spot;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameShared;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/**
 * The Editor Monitor: the editor's picture on a panel that floats in front of the player and moves with them (ADR 0004). {@code H}
 * shows or hides it. While it is out and in view it asks the editor for frames. In Focus
 * ({@link MonitorFocusScreen}) the panel moves in front of the camera and fills most of the view.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class EditorMonitor {

    private static final int FACE_COLOUR = 0xFF141414;
    private static final int TEXT_COLOUR = 0xFFFFFFFF;
    /** Blocks per font unit for the status text, unless the text is too long for the panel. */
    private static final float TEXT_SCALE = 0.01f;
    /** The share of the panel's width that status text may take. */
    private static final float TEXT_WIDTH_SHARE = 0.9f;
    /** A frame round the panel is this share of its width on each side. */
    private static final float FRAME_WIDTH_SHARE = 1f / 32;
    /** Height over width before the first picture, as in a 16:9 window. */
    private static final double DEFAULT_ASPECT = 9.0 / 16.0;
    /** The share of the view the panel fills in Focus, and the ticks it takes to get there or back. */
    private static final double FOCUS_FILL = 0.9;
    private static final float FOCUS_TICKS = 5f;

    private static final MonitorPlacement PLACEMENT = new MonitorPlacement();
    /** Reused every frame: panel space to view space, and the same for the status text. */
    private static final Matrix4f PANEL_TO_VIEW = new Matrix4f();
    private static final Matrix4f PANEL_TO_WORLD = new Matrix4f();
    private static final Matrix4f TEXT_TO_VIEW = new Matrix4f();
    /** The last frame's camera-relative world to clip space, and back, so Focus can map the pointer onto the panel drawn there. */
    private static final Matrix4f WORLD_TO_CLIP = new Matrix4f();
    private static final Matrix4f CLIP_TO_WORLD = new Matrix4f();

    private static boolean out;
    /** Whether the panel's depth went in this frame, so its colour goes in after the entities. */
    private static boolean placed;
    /** How far into Focus the panel is, from 0 to 1, now and at the last tick. */
    private static float focus;
    private static float previousFocus;
    private static boolean wasFocused;
    private static @Nullable MonitorPanel lastPanel;
    private static double lastCameraX;
    private static double lastCameraY;
    private static double lastCameraZ;

    private EditorMonitor() {
    }

    public static boolean isOut() {
        return out;
    }

    /** The direction the panel floats in. */
    public static double anchorYaw() {
        return PLACEMENT.anchorYaw();
    }

    /** Whether Focus hides Minecraft's HUD, as it does from the moment it begins to bring the panel in until it is gone. */
    static boolean hidesHud() {
        return focus > 0f;
    }

    /** Whether the panel is in the world: out, not hidden by a game, and with an editor. */
    static boolean inWorld(Minecraft minecraft) {
        return out && !GamePlay.hidesMonitor() && EditorSessions.current() != null && minecraft.player != null;
    }

    /** What the editor is doing while there is no picture. */
    private static Component status(EditorSession session) {
        return switch (session.state()) {
            case STARTING, CONNECTED -> Component.translatable("gdinmc.editor.starting");
            case ENDED -> Component.translatable("gdinmc.editor.ended", session.endReason());
        };
    }

    /** Puts the monitor out, straight in front of the player. */
    static void show(Minecraft minecraft) {
        out = true;
        if (minecraft.player != null) {
            PLACEMENT.reset(minecraft.player.getYRot());
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (KeyMappings.TOGGLE_MONITOR.consumeClick()) {
            if (minecraft.screen != null || minecraft.level == null) {
                continue;
            }
            if (GamePlay.hidesMonitor()) {
                GamePlay.showMonitor();
            } else if (out) {
                out = false;
            } else if (EditorSessions.running()) {
                show(minecraft);
            } else {
                // The project picker, then the monitor once the editor starts.
                EditorSessions.openEditor(minecraft, true, true);
            }
        }
        boolean focused = minecraft.screen instanceof MonitorFocusScreen;
        if (wasFocused && !focused && minecraft.player != null) {
            // Back to floating straight ahead, wherever the player looked when Focus began.
            PLACEMENT.reset(minecraft.player.getYRot());
        }
        wasFocused = focused;
        previousFocus = focus;
        focus = Math.clamp(focus + (focused ? 1f : -1f) / FOCUS_TICKS, 0f, 1f);
        if (out && minecraft.player != null) {
            PLACEMENT.tick(minecraft.player.getYRot());
        }
    }

    /** In Focus the panel covers most of the view, and the hand and the HUD would cover the editor. */
    @SubscribeEvent
    public static void onRenderHand(RenderHandEvent event) {
        if (focus > 0f) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Pre event) {
        if (focus > 0f) {
            event.setCanceled(true);
            Watching.drawSign(event.getGuiGraphics());
        }
    }

    /**
     * Two passes, so blocks never hide the panel, while whatever stands in front of it, the player's own character in third person
     * included, still draws over it. After the solid blocks and before the entities, the panel's depth replaces theirs. After the
     * entities, the panel's colour goes in wherever nothing nearer was drawn.
     */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            placed = place(event);
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES && placed && lastPanel != null) {
            placed = false;
            Minecraft minecraft = Minecraft.getInstance();
            EditorSession session = EditorSessions.current();
            EditorTexture game = GameScreen.panelPicture();
            EditorTexture texture = game != null ? game : EditorSessions.texture(minecraft);
            boolean showsPicture = game != null || session != null && session.state() != EditorSession.State.ENDED
                    && session.framesReceived() > 0 && texture.width() > 0;
            draw(minecraft, event, lastPanel, showsPicture ? texture : null,
                    showsPicture || session == null ? null : status(session), false, 0);
        }
    }

    /**
     * Copies the newest picture the editor shared on the GPU into {@code texture}, after the one that came over the connection, as the
     * connection's reader keeps only the newer of the two waiting.
     */
    private static void takeShared(Minecraft minecraft, EditorSession session, EditorTexture texture) {
        SharedPictures<FrameShared> share = EditorSessions.share(session);
        var target = minecraft.getMainRenderTarget();
        // The editor's window has Minecraft's size.
        share.follow(session, target.width, target.height);
        FrameShared shared = share.take(session);
        if (shared != null) {
            texture.copyFrom(share.texture(shared.slot(), 0), shared.width(), shared.height());
            // The slot goes back once GL has made the copy.
            share.show(session, shared);
            share.show(session, null);
        }
    }

    /** Places this frame's panel, asks for a frame while it is in view, and puts the panel's depth in. False when there is none. */
    private static boolean place(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        EditorSession session = EditorSessions.current();
        if (!inWorld(minecraft) || session == null) {
            return false;
        }
        // A 2D game shows its own picture there, while the editor's waits.
        EditorTexture game = GameScreen.panelPicture();
        EditorTexture texture = game != null ? game : EditorSessions.texture(minecraft);
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 eyes = minecraft.player.getEyePosition(partialTick);
        double aspect = texture.width() > 0 ? (double) texture.height() / texture.width() : DEFAULT_ASPECT;
        double width = ClientConfig.MONITOR_WIDTH.get();
        MonitorPanel panel = MonitorPanel.floating(eyes.x, eyes.y, eyes.z, PLACEMENT.anchorYaw(partialTick),
                ClientConfig.MONITOR_DISTANCE.get(), width, aspect);
        Camera camera = event.getCamera();
        Vec3 at = camera.getPosition();
        float into = previousFocus + (focus - previousFocus) * partialTick;
        if (into > 0f) {
            Matrix4f projection = event.getProjectionMatrix();
            MonitorPanel focused = MonitorPanel.focused(at.x, at.y, at.z, camera.getYRot(), camera.getXRot(), width,
                    aspect, 1.0 / projection.m00(), 1.0 / projection.m11(), FOCUS_FILL);
            // Eased in and out.
            panel = MonitorPanel.blend(panel, focused, into * into * (3 - 2 * into));
        }
        lastPanel = panel;
        lastCameraX = at.x;
        lastCameraY = at.y;
        lastCameraZ = at.z;
        WORLD_TO_CLIP.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        CLIP_TO_WORLD.set(WORLD_TO_CLIP).invert();
        // A panel out of view asks for nothing, so it costs the editor nothing.
        if (game == null && session.state() != EditorSession.State.ENDED && event.getFrustum().isVisible(bounds(panel))) {
            // Focus needs every pixel to point at; a panel at rest often covers fewer pixels than the editor has.
            session.pictureScale(into == 0f
                    ? MonitorPlacement.pictureDivisor(width, ClientConfig.MONITOR_DISTANCE.get(), 1.0 / event.getProjectionMatrix().m00())
                    : 1);
            session.uploadLatestFrame(texture::upload);
            // The session drops what it sends before the Bridge connects, the offer included.
            if (EditorTexture.copiesTextures() && session.state() == EditorSession.State.CONNECTED) {
                takeShared(minecraft, session, texture);
            }
            session.requestFrame();
        } else if (session.state() == EditorSession.State.ENDED) {
            EditorSessions.freeShare();
        }
        writeDepth(event, panel);
        return true;
    }

    /** Whether a window pixel shows the panel as last drawn. */
    static boolean onPanel(int windowX, int windowY) {
        Spot spot = spotAt(windowX, windowY);
        return spot != null && spot.inside();
    }

    /**
     * The editor pixel a window pixel shows on the panel as last drawn; past the panel's edge, the nearest one on it. The editor's
     * window is as big as Minecraft's, while the picture on the panel may be half size.
     */
    static int[] editorPixel(int windowX, int windowY) {
        Window window = Minecraft.getInstance().getWindow();
        Spot spot = spotAt(windowX, windowY);
        // Only a ray parallel to the panel or away from it misses, and Focus keeps the panel facing the camera.
        double u = spot == null ? 0.5 : spot.u();
        double v = spot == null ? 0.5 : spot.v();
        return new int[] {pixel(u, window.getWidth()), pixel(v, window.getHeight())};
    }

    /** The window pixel that shows an editor pixel on the panel as last drawn. */
    static int[] windowPixel(int editorX, int editorY) {
        Window window = Minecraft.getInstance().getWindow();
        EditorTexture texture = EditorSessions.texture(Minecraft.getInstance());
        if (lastPanel == null || texture.width() == 0) {
            return new int[] {editorX, editorY};
        }
        double[] point = lastPanel.pointAt((editorX + 0.5) / window.getWidth(), (editorY + 0.5) / window.getHeight());
        Vector3f clip = WORLD_TO_CLIP.transformProject((float) (point[0] - lastCameraX), (float) (point[1] - lastCameraY),
                (float) (point[2] - lastCameraZ), new Vector3f());
        return new int[] {pixel((clip.x + 1) / 2, window.getWidth()), pixel((1 - clip.y) / 2, window.getHeight())};
    }

    /** Where the view ray through a window pixel's middle meets the panel's plane as last drawn. */
    private static @Nullable Spot spotAt(int windowX, int windowY) {
        if (lastPanel == null) {
            return null;
        }
        Window window = Minecraft.getInstance().getWindow();
        float x = 2f * (windowX + 0.5f) / window.getWidth() - 1f;
        float y = 1f - 2f * (windowY + 0.5f) / window.getHeight();
        // Two points on the ray: on the near plane, and half way into the depth range.
        Vector3f near = CLIP_TO_WORLD.transformProject(x, y, -1f, new Vector3f());
        Vector3f further = CLIP_TO_WORLD.transformProject(x, y, 0f, new Vector3f());
        return lastPanel.spotAt(lastCameraX + near.x, lastCameraY + near.y, lastCameraZ + near.z, further.x - near.x,
                further.y - near.y, further.z - near.z);
    }

    /** A share from 0 to 1 of a size in pixels, as the pixel it falls in. */
    private static int pixel(double share, int size) {
        return Math.clamp((long) Math.floor(share * size), 0, Math.max(0, size - 1));
    }

    private static AABB bounds(MonitorPanel panel) {
        double[] topLeft = panel.pointAt(0, 0);
        double[] bottomRight = panel.pointAt(1, 1);
        return new AABB(topLeft[0], topLeft[1], topLeft[2], bottomRight[0], bottomRight[1], bottomRight[2]);
    }

    /**
     * The panel's depth, whatever was drawn there before, with no colour. Pushed back a hair, so the colour drawn on the same spot
     * later passes the depth test.
     */
    private static void writeDepth(RenderLevelStageEvent event, MonitorPanel panel) {
        Matrix4f toView = toView(event, panel);
        float right = (float) panel.width() / 2;
        float top = (float) panel.height() / 2;
        Matrix4fStack modelView = enterPanelSpace();
        RenderSystem.colorMask(false, false, false, false);
        // With the depth test off, OpenGL writes no depth either.
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_ALWAYS);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(1f, 1f);
        RenderSystem.setShader(GameRenderer::getPositionShader);
        BufferBuilder face = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        face.addVertex(toView, -right, top, 0);
        face.addVertex(toView, right, top, 0);
        face.addVertex(toView, right, -top, 0);
        face.addVertex(toView, -right, -top, 0);
        BufferUploader.drawWithShader(face.buildOrThrow());
        RenderSystem.polygonOffset(0f, 0f);
        RenderSystem.disablePolygonOffset();
        RenderSystem.enableCull();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.colorMask(true, true, true, true);
        leavePanelSpace(modelView);
    }

    /**
     * After the entities, where nothing nearer was drawn. The hand and, outside Focus, the HUD draw over it. The back is a dark face;
     * the front is {@code picture}, or without one a dark face with {@code status} on it, if any. The Owner's own panel put its depth
     * in earlier; another player's panel writes it here, so whatever is drawn later in front of it covers it. A {@code frameColour}
     * other than 0 puts a frame of that colour round the panel, seen from both sides.
     */
    static void draw(Minecraft minecraft, RenderLevelStageEvent event, MonitorPanel panel, @Nullable EditorTexture picture,
            @Nullable Component status, boolean writeDepth, int frameColour) {
        Matrix4f toView = toView(event, panel);
        float right = (float) panel.width() / 2;
        float top = (float) panel.height() / 2;
        Matrix4fStack modelView = enterPanelSpace();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(writeDepth);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder faces = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // Wound clockwise as the viewer in front sees it, so with culling only a viewer behind the panel sees this face.
        faces.addVertex(toView, -right, top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, right, top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, right, -top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, -right, -top, 0).setColor(FACE_COLOUR);
        if (picture == null) {
            // Counter-clockwise as the viewer in front sees it.
            faces.addVertex(toView, -right, top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, -right, -top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, right, -top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, right, top, 0).setColor(FACE_COLOUR);
        }
        if (frameColour != 0) {
            // Outside the panel's edge, so it covers none of the picture.
            float border = (float) panel.width() * FRAME_WIDTH_SHARE;
            addStrip(faces, toView, -right - border, top, right + border, top + border, frameColour);
            addStrip(faces, toView, -right - border, -top - border, right + border, -top, frameColour);
            addStrip(faces, toView, -right - border, -top, -right, top, frameColour);
            addStrip(faces, toView, right, -top, right + border, top, frameColour);
        }
        BufferUploader.drawWithShader(faces.buildOrThrow());

        if (picture != null) {
            // The panel shows the picture at half to nine tenths of its size, where linear filtering keeps text from breaking up.
            picture.filter(true);
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, picture.getId());
            BufferBuilder image = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            image.addVertex(toView, -right, top, 0).setUv(0f, 0f);
            image.addVertex(toView, -right, -top, 0).setUv(0f, 1f);
            image.addVertex(toView, right, -top, 0).setUv(1f, 1f);
            image.addVertex(toView, right, top, 0).setUv(1f, 0f);
            BufferUploader.drawWithShader(image.buildOrThrow());
        } else if (status != null) {
            drawStatus(minecraft.font, minecraft.renderBuffers().bufferSource(), toView, (float) panel.width(), status);
        }

        RenderSystem.depthMask(true);
        leavePanelSpace(modelView);
    }

    /** A rectangle in the panel's plane, wound both ways so culling keeps it from either side. */
    private static void addStrip(BufferBuilder faces, Matrix4f toView, float left, float bottom, float right, float top, int colour) {
        faces.addVertex(toView, left, top, 0).setColor(colour);
        faces.addVertex(toView, left, bottom, 0).setColor(colour);
        faces.addVertex(toView, right, bottom, 0).setColor(colour);
        faces.addVertex(toView, right, top, 0).setColor(colour);
        faces.addVertex(toView, left, top, 0).setColor(colour);
        faces.addVertex(toView, right, top, 0).setColor(colour);
        faces.addVertex(toView, right, bottom, 0).setColor(colour);
        faces.addVertex(toView, left, bottom, 0).setColor(colour);
    }

    /** Panel space, x to the viewer's right, y up and z toward the viewer in blocks from the panel's centre, to view space. */
    private static Matrix4f toView(RenderLevelStageEvent event, MonitorPanel panel) {
        Vec3 camera = event.getCamera().getPosition();
        PANEL_TO_WORLD.set((float) panel.rightX(), (float) panel.rightY(), (float) panel.rightZ(), 0f, (float) panel.upX(),
                (float) panel.upY(), (float) panel.upZ(), 0f, (float) panel.normalX(), (float) panel.normalY(), (float) panel.normalZ(),
                0f, (float) (panel.centreX() - camera.x), (float) (panel.centreY() - camera.y), (float) (panel.centreZ() - camera.z), 1f);
        return PANEL_TO_VIEW.set(event.getModelViewMatrix()).mul(PANEL_TO_WORLD);
    }

    /** The vertices carry the whole view transform, so the model-view matrix the level may have set is put aside. */
    private static Matrix4fStack enterPanelSpace() {
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.identity();
        RenderSystem.applyModelViewMatrix();
        return modelView;
    }

    private static void leavePanelSpace(Matrix4fStack modelView) {
        modelView.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    private static void drawStatus(Font font, MultiBufferSource.BufferSource buffers, Matrix4f toView, float panelWidth,
            Component status) {
        float scale = Math.min(TEXT_SCALE, panelWidth * TEXT_WIDTH_SHARE / Math.max(1, font.width(status)));
        // A hair in front of the face; font units run down the panel.
        TEXT_TO_VIEW.set(toView).translate(0f, 0f, 0.001f).scale(scale, -scale, scale);
        font.drawInBatch(status, -font.width(status) / 2f, -font.lineHeight / 2f, TEXT_COLOUR, false, TEXT_TO_VIEW, buffers,
                Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
    }
}
