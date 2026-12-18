package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.game.ViewPose;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

/**
 * Shows each running game's own picture of its world in Minecraft's (ADR 0008). Every frame it sends each game a VIEW, Minecraft's
 * camera in the game's space, and lays the newest picture the game drew over the frame: its solid pixels after the entities, at
 * Minecraft's depth for their distance, so blocks and entities hide them and they hide what is behind them; the rest after the
 * translucent blocks, blended over. A game's window, behind Minecraft's, follows Minecraft's window. Render thread only.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GameViewRenderer {

    /** VIEWs a game may leave unanswered. It draws only the newest it has, so a few cover the time a picture takes. */
    private static final int VIEWS_IN_FLIGHT = 3;
    /** The poses of the last VIEWs sent, by view id modulo this, so a picture is read with the pose it was drawn for. */
    private static final int SENT_POSES = 8;
    private static final int SOLID_PASS = 0;
    private static final int BLENDED_PASS = 1;

    /** Per slot, the game shown from it, or null. */
    private static final ShownGame[] GAMES = new ShownGame[GameLink.MAX_GAMES];

    private static @Nullable ShaderInstance shader;
    private static @Nullable Uniform gameNearFar;
    private static @Nullable Uniform minecraftDepth;
    private static @Nullable Uniform tanHalfFov;
    private static @Nullable Uniform viewToWorld;
    private static @Nullable Uniform pass;

    /** Reused every frame. */
    private static final float[] PROJECTION = new float[16];
    private static final float[] MODEL_VIEW = new float[16];
    private static final Matrix3f VIEW_TO_WORLD = new Matrix3f();
    /** Minecraft's depth terms in this frame, the same for every game. */
    private static float depthAtInfinity;
    private static float depthPerInverseDistance;
    /** Minecraft's projection times its model view in the last frame, and its camera then, for the client test run. */
    private static final Matrix4f LAST_CLIP = new Matrix4f();
    private static Vec3 lastCamera = Vec3.ZERO;

    private GameViewRenderer() {
    }

    /** Mod bus. */
    public static void registerShaders(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, "game_view"), DefaultVertexFormat.POSITION),
                    GameViewRenderer::loaded);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the game view shader", e);
        }
    }

    private static void loaded(ShaderInstance loaded) {
        gameNearFar = uniform(loaded, "GameNearFar");
        minecraftDepth = uniform(loaded, "MinecraftDepth");
        tanHalfFov = uniform(loaded, "TanHalfFov");
        viewToWorld = uniform(loaded, "ViewToWorld");
        pass = uniform(loaded, "Pass");
        shader = loaded;
    }

    private static Uniform uniform(ShaderInstance loaded, String name) {
        Uniform uniform = loaded.getUniform(name);
        if (uniform == null) {
            throw new IllegalStateException("The game view shader lost its uniform " + name);
        }
        return uniform;
    }

    /** Starts showing {@code game} from {@code slot}, once its view link joins, after freeing what the last game there left. */
    static void start(int slot, GameLink.Game game, Placement placement) {
        end(slot);
        GAMES[slot] = new ShownGame(game, placement);
    }

    /** Frees the textures of the game in {@code slot}, at the game's ending. */
    static void end(int slot) {
        ShownGame game = GAMES[slot];
        if (game != null) {
            GAMES[slot] = null;
            game.free();
        }
    }

    @SubscribeEvent
    public static void onShuttingDown(GameShuttingDownEvent event) {
        for (int slot = 0; slot < GAMES.length; slot++) {
            end(slot);
        }
    }

    /** Whether the game in {@code slot} shows its own picture, so its objects need not be drawn. */
    static boolean showing(int slot) {
        return GAMES[slot] != null && GAMES[slot].shown != null;
    }

    /** Pictures shown from {@code slot} so far, for the client test run. */
    static long picturesShown(int slot) {
        return GAMES[slot] == null ? 0 : GAMES[slot].picturesShown;
    }

    /** How many VIEWs went to the game in {@code slot} after the one its shown picture answers, for the client test run. */
    static int viewsBehind(int slot) {
        ShownGame game = GAMES[slot];
        return game == null || game.shown == null ? -1 : game.nextView - 1 - game.shown.view();
    }

    /** Puts each game's window, as a native handle, into {@code windows} from {@code at} on, and returns how many it put. */
    static int gameWindows(long[] windows, int at) {
        int count = 0;
        for (ShownGame game : GAMES) {
            GameLink.View view = game == null ? null : game.game.view();
            if (view != null && view.isOpen() && view.window() != 0) {
                windows[at + count++] = view.window();
            }
        }
        return count;
    }

    /**
     * For the client test run: the pixel of Minecraft's last frame, counted from its top left, that shows the world point x, y, z, or
     * false when the point is behind the camera.
     */
    static boolean screenPixel(double x, double y, double z, int[] pixel) {
        Vector4f clip = LAST_CLIP.transform(new Vector4f((float) (x - lastCamera.x), (float) (y - lastCamera.y), (float) (z - lastCamera.z),
                1f));
        if (clip.w <= 0) {
            return false;
        }
        var target = Minecraft.getInstance().getMainRenderTarget();
        pixel[0] = (int) ((clip.x / clip.w * 0.5f + 0.5f) * target.width);
        pixel[1] = (int) ((0.5f - clip.y / clip.w * 0.5f) * target.height);
        return true;
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            draw(BLENDED_PASS, event);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        event.getProjectionMatrix().get(PROJECTION);
        event.getModelViewMatrix().get(MODEL_VIEW);
        Vec3 camera = event.getCamera().getPosition();
        LAST_CLIP.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        lastCamera = camera;
        for (ShownGame game : GAMES) {
            GameLink.View view = game == null ? null : game.game.view();
            if (view != null && view.isOpen()) {
                game.follow(minecraft, view);
                game.ask(minecraft, view, camera);
                game.take(view);
            }
        }
        draw(SOLID_PASS, event);
    }

    private static void draw(int drawnPass, RenderLevelStageEvent event) {
        if (shader == null) {
            return;
        }
        boolean began = false;
        for (ShownGame game : GAMES) {
            if (game == null || game.shown == null) {
                continue;
            }
            if (!began) {
                began = true;
                begin(drawnPass, event);
            }
            gameNearFar.set(game.shownPose.near, game.shownPose.far);
            shader.setSampler("ColourSampler", game.colour.getId());
            shader.setSampler("DepthSampler", game.depth.getId());
            shader.apply();
            BufferBuilder quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            quad.addVertex(-1, -1, 0);
            quad.addVertex(1, -1, 0);
            quad.addVertex(1, 1, 0);
            quad.addVertex(-1, 1, 0);
            BufferUploader.draw(quad.buildOrThrow());
        }
        if (began) {
            shader.clear();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
        }
    }

    private static void begin(int drawnPass, RenderLevelStageEvent event) {
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.disableCull();
        if (drawnPass == SOLID_PASS) {
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
        } else {
            // The game's colour is premultiplied.
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            RenderSystem.depthMask(false);
        }
        pass.set(drawnPass);
        minecraftDepth.set(depthAtInfinity, depthPerInverseDistance);
        // Fog needs only roughly where a pixel is, so the bobbing's small turn is left out.
        tanHalfFov.set(1f / PROJECTION[0], 1f / PROJECTION[5]);
        viewToWorld.set(VIEW_TO_WORLD.set(event.getModelViewMatrix()).transpose());
        shader.FOG_START.set(RenderSystem.getShaderFogStart());
        shader.FOG_END.set(RenderSystem.getShaderFogEnd());
        shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
    }

    /** One game and what it showed. */
    private static final class ShownGame {

        private final GameLink.Game game;
        private final Placement placement;
        private final ViewPose[] sent = new ViewPose[SENT_POSES];
        private final ViewPose current = new ViewPose();
        private final ViewPose shownPose = new ViewPose();
        private int nextView;
        private @Nullable WindowRect sentWindow;
        private boolean focusTakenBack;
        private @Nullable EditorTexture colour;
        private @Nullable EditorTexture depth;
        private @Nullable ViewFrameHead shown;
        private long picturesShown;

        private ShownGame(GameLink.Game game, Placement placement) {
            this.game = game;
            this.placement = placement;
            for (int i = 0; i < SENT_POSES; i++) {
                sent[i] = new ViewPose();
            }
        }

        /** The game's window sits behind Minecraft's, at its place and size, and gives Minecraft back the focus it took. */
        private void follow(Minecraft minecraft, GameLink.View view) {
            Window window = minecraft.getWindow();
            if (!focusTakenBack) {
                focusTakenBack = true;
                WindowStacking.takeFocusBack(window.getWindow(), view.window(), view.process());
            }
            WindowRect rect = new WindowRect(window.getX(), window.getY(), window.getWidth(), window.getHeight());
            if (!rect.equals(sentWindow)) {
                sentWindow = rect;
                view.send(Messages.encodeWindowRect(rect));
            }
        }

        /** Sends this frame's camera, unless the game has {@link #VIEWS_IN_FLIGHT} VIEWs it has not answered. */
        private void ask(Minecraft minecraft, GameLink.View view, Vec3 camera) {
            current.set(PROJECTION, MODEL_VIEW, camera.x, camera.y, camera.z, placement);
            depthAtInfinity = current.depthAtInfinity;
            depthPerInverseDistance = current.depthPerInverseDistance;
            ViewFrameHead newest = view.pictures().newestMeta();
            int answered = newest == null ? -1 : newest.view();
            if (nextView - 1 - answered >= VIEWS_IN_FLIGHT) {
                return;
            }
            sent[Math.floorMod(nextView, SENT_POSES)].copy(current);
            var target = minecraft.getMainRenderTarget();
            view.send(Messages.encodeView(nextView, target.width, target.height, current.origin, current.basis, current.tanHalfFovY,
                    current.near, current.far));
            nextView++;
        }

        /** Uploads the newest picture, if one came since the last frame, with the pose it was drawn for. */
        private void take(GameLink.View view) {
            view.pictures().takeNew((picture, head) -> {
                if (colour == null) {
                    colour = new EditorTexture();
                    depth = new EditorTexture();
                }
                int bytes = head.pictureBytes();
                colour.upload(picture, head.width(), head.height());
                depth.upload(picture.slice(bytes, bytes), head.width(), head.height());
                shownPose.copy(sent[Math.floorMod(head.view(), SENT_POSES)]);
                shown = head;
                picturesShown++;
            });
        }

        private void free() {
            if (colour != null) {
                colour.releaseId();
                depth.releaseId();
            }
        }
    }
}
