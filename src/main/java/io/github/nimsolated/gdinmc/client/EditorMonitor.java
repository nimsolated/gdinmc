package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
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
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;

/**
 * The Editor Monitor: the editor's picture on a panel that floats in front of the player and moves with them (ADR 0004). {@code H}
 * shows or hides it. While it is out and in view it asks the editor for frames, as the open Editor Screen does.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class EditorMonitor {

    private static final int FACE_COLOUR = 0xFF141414;
    private static final int TEXT_COLOUR = 0xFFFFFFFF;
    /** Blocks per font unit for the status text, unless the text is too long for the panel. */
    private static final float TEXT_SCALE = 0.01f;
    /** The share of the panel's width that status text may take. */
    private static final float TEXT_WIDTH_SHARE = 0.9f;
    /** Height over width before the first picture, as in a 16:9 window. */
    private static final double DEFAULT_ASPECT = 9.0 / 16.0;

    private static final MonitorPlacement PLACEMENT = new MonitorPlacement();
    /** Reused every frame: panel space to view space, and the same for the status text. */
    private static final Matrix4f PANEL_TO_VIEW = new Matrix4f();
    private static final Matrix4f PANEL_TO_WORLD = new Matrix4f();
    private static final Matrix4f TEXT_TO_VIEW = new Matrix4f();

    private static boolean out;

    private EditorMonitor() {
    }

    public static boolean isOut() {
        return out;
    }

    /** The direction the panel floats in, for the client test run. */
    public static double anchorYaw() {
        return PLACEMENT.anchorYaw();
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
            if (out) {
                out = false;
            } else if (EditorSessions.running()) {
                show(minecraft);
            } else {
                // The project picker, then the monitor once the editor starts.
                EditorSessions.openEditor(minecraft, true, true);
            }
        }
        if (out && minecraft.player != null) {
            PLACEMENT.tick(minecraft.player.getYRot());
        }
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        EditorSession session = EditorSessions.current();
        // The open Editor Screen covers the window and asks for frames itself.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !out || session == null || minecraft.player == null
                || minecraft.screen != null && minecraft.screen.getClass() == EditorScreen.class) {
            return;
        }
        EditorTexture texture = EditorSessions.texture(minecraft);
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 eyes = minecraft.player.getEyePosition(partialTick);
        double aspect = texture.width() > 0 ? (double) texture.height() / texture.width() : DEFAULT_ASPECT;
        MonitorPanel panel = MonitorPanel.floating(eyes.x, eyes.y, eyes.z, PLACEMENT.anchorYaw(partialTick), MonitorPlacement.DISTANCE,
                MonitorPlacement.WIDTH, aspect);
        boolean ended = session.state() == EditorSession.State.ENDED;
        // A panel out of view asks for nothing, so it costs the editor nothing.
        if (!ended && event.getFrustum().isVisible(bounds(panel))) {
            session.uploadLatestFrame(texture::upload);
            session.requestFrame();
        }
        boolean showsPicture = !ended && session.framesReceived() > 0 && texture.width() > 0;
        draw(minecraft, event, panel, texture, showsPicture ? null : EditorScreen.status(session));
    }

    private static AABB bounds(MonitorPanel panel) {
        double[] topLeft = panel.pointAt(0, 0);
        double[] bottomRight = panel.pointAt(1, 1);
        return new AABB(topLeft[0], topLeft[1], topLeft[2], bottomRight[0], bottomRight[1], bottomRight[2]);
    }

    /**
     * After the world and before the hand, with the depth test off, so blocks never hide the panel and the hand and the HUD still draw
     * over it. The back is a dark face; the front is the picture, or a dark face with {@code status} on it.
     */
    private static void draw(Minecraft minecraft, RenderLevelStageEvent event, MonitorPanel panel, EditorTexture texture,
            @Nullable Component status) {
        Vec3 camera = event.getCamera().getPosition();
        // Panel space: x to the viewer's right, y up and z toward the viewer, in blocks from the panel's centre.
        PANEL_TO_WORLD.set((float) panel.rightX(), (float) panel.rightY(), (float) panel.rightZ(), 0f, (float) panel.upX(),
                (float) panel.upY(), (float) panel.upZ(), 0f, (float) panel.normalX(), (float) panel.normalY(), (float) panel.normalZ(),
                0f, (float) (panel.centreX() - camera.x), (float) (panel.centreY() - camera.y), (float) (panel.centreZ() - camera.z), 1f);
        Matrix4f toView = PANEL_TO_VIEW.set(event.getModelViewMatrix()).mul(PANEL_TO_WORLD);
        float right = (float) panel.width() / 2;
        float top = (float) panel.height() / 2;

        // AFTER_LEVEL comes after the level's own view matrix is gone; the vertices carry all of it.
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder faces = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        // Wound clockwise as the viewer in front sees it, so with culling only a viewer behind the panel sees this face.
        faces.addVertex(toView, -right, top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, right, top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, right, -top, 0).setColor(FACE_COLOUR);
        faces.addVertex(toView, -right, -top, 0).setColor(FACE_COLOUR);
        if (status != null) {
            // Counter-clockwise as the viewer in front sees it.
            faces.addVertex(toView, -right, top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, -right, -top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, right, -top, 0).setColor(FACE_COLOUR);
            faces.addVertex(toView, right, top, 0).setColor(FACE_COLOUR);
        }
        BufferUploader.drawWithShader(faces.buildOrThrow());

        if (status == null) {
            // The panel shows the picture at half to nine tenths of its size, where linear filtering keeps text from breaking up.
            texture.filter(true);
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, EditorTexture.ID);
            BufferBuilder picture = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            picture.addVertex(toView, -right, top, 0).setUv(0f, 0f);
            picture.addVertex(toView, -right, -top, 0).setUv(0f, 1f);
            picture.addVertex(toView, right, -top, 0).setUv(1f, 1f);
            picture.addVertex(toView, right, top, 0).setUv(1f, 0f);
            BufferUploader.drawWithShader(picture.buildOrThrow());
        } else {
            drawStatus(minecraft.font, minecraft.renderBuffers().bufferSource(), toView, (float) panel.width(), status);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        modelView.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    private static void drawStatus(Font font, MultiBufferSource.BufferSource buffers, Matrix4f toView, float panelWidth,
            Component status) {
        float scale = Math.min(TEXT_SCALE, panelWidth * TEXT_WIDTH_SHARE / Math.max(1, font.width(status)));
        // A hair in front of the face; font units run down the panel.
        TEXT_TO_VIEW.set(toView).translate(0f, 0f, 0.001f).scale(scale, -scale, scale);
        font.drawInBatch(status, -font.width(status) / 2f, -font.lineHeight / 2f, TEXT_COLOUR, false, TEXT_TO_VIEW, buffers,
                Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
    }
}
