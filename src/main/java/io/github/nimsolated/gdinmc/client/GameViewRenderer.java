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
import io.github.nimsolated.gdinmc.protocol.Messages.ViewBounds;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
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
 * translucent blocks, blended over. The camera has moved since the game drew the picture, so each pixel is moved to where the camera
 * now sees it, by its distance. A game's window, behind Minecraft's, follows Minecraft's window. A picture comes over the view link or,
 * when the game shares them, in a slot of its pool on the GPU (SharedPictures), and whichever answers the newer VIEW shows. Render
 * thread only.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GameViewRenderer {

    /** VIEWs a game may leave unanswered. It draws only the newest it has, so a few cover the time a picture takes. */
    private static final int VIEWS_IN_FLIGHT = 3;
    /** The poses of the last VIEWs sent, by view id modulo this, so a picture is read with the pose it was drawn for. */
    private static final int SENT_POSES = 8;
    /**
     * [P] How far the picture reaches past each edge of the screen, as a share of the way from the screen's centre to that edge, so a
     * turn still finds picture at the edges. The picture keeps the screen's pixel size.
     */
    private static final float PICTURE_MARGIN = 0.1f;
    /**
     * [P] The game's picture covers only the pixels that show what it draws, padded by this many against the bounds lagging behind a
     * moving object, in steps of this many from the full picture's bottom left so its size changes seldom.
     */
    private static final int PICTURE_PADDING = 32;
    private static final int PICTURE_STEP = 64;
    private static final int SOLID_PASS = 0;
    private static final int BLENDED_PASS = 1;

    /** Per slot, the game shown from it, or null. */
    private static final ShownGame[] GAMES = new ShownGame[GameLink.MAX_GAMES];

    private static @Nullable ShaderInstance shader;
    /** Minecraft's projection times its model view in the last frame, and its camera then, for the client test run. */
    private static final Matrix4f LAST_CLIP = new Matrix4f();
    private static Vec3 lastCamera = Vec3.ZERO;
    /** Whether the player was told this session that a shader pack keeps the games out of its light. */
    private static boolean toldOfThePack;
    private static @Nullable Uniform gameNearFar;
    private static @Nullable Uniform minecraftDepth;
    private static @Nullable Uniform tanHalfFov;
    private static @Nullable Uniform pictureTanMin;
    private static @Nullable Uniform pictureTanMax;
    private static @Nullable Uniform pictureToView;
    private static @Nullable Uniform pictureToViewShift;
    private static @Nullable Uniform viewToWorld;
    private static @Nullable Uniform pass;
    private static @Nullable Uniform pictureSize;
    private static @Nullable Uniform depthIsFloat;

    /** Reused every frame. */
    private static final float[] PROJECTION = new float[16];
    private static final float[] MODEL_VIEW = new float[16];
    private static final Matrix3f VIEW_TO_WORLD = new Matrix3f();
    private static final float[] PICTURE_TO_VIEW = new float[9];
    private static final float[] PICTURE_TO_VIEW_SHIFT = new float[3];
    /** Minecraft's depth terms in this frame, the same for every game. */
    private static float depthAtInfinity;
    private static float depthPerInverseDistance;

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
        pictureTanMin = uniform(loaded, "PictureTanMin");
        pictureTanMax = uniform(loaded, "PictureTanMax");
        pictureToView = uniform(loaded, "PictureToView");
        pictureToViewShift = uniform(loaded, "PictureToViewShift");
        viewToWorld = uniform(loaded, "ViewToWorld");
        pass = uniform(loaded, "Pass");
        pictureSize = uniform(loaded, "PictureSize");
        depthIsFloat = uniform(loaded, "DepthIsFloat");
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
        GAMES[slot] = new ShownGame(game, placement, slot);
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

    /** Whether the game in {@code slot} shows its own picture. */
    static boolean showing(int slot) {
        ShownGame game = GAMES[slot];
        return game != null && game.shows();
    }

    /** The full picture's side for a screen side of {@code screenPixels}: {@link #PICTURE_MARGIN} past each edge, whole pixels. */
    static int fullPictureSize(int screenPixels) {
        return screenPixels + 2 * Math.round(screenPixels * PICTURE_MARGIN / 2);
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

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_ENTITIES && stage != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS
                && stage != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        boolean shaderPack = ShaderPacks.inUse();
        if (shaderPack && ShaderPacks.drawingShadows()) {
            return;
        }
        if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            if (!shaderPack) {
                draw(BLENDED_PASS, event);
            }
            return;
        }
        if (stage == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (shaderPack) {
                drawOverThePack(event);
            }
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        event.getProjectionMatrix().get(PROJECTION);
        event.getModelViewMatrix().get(MODEL_VIEW);
        Vec3 camera = event.getCamera().getPosition();
        LAST_CLIP.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        lastCamera = camera;
        UploadBuffers.deleteRetired();
        for (ShownGame game : GAMES) {
            GameLink.View view = game == null ? null : game.game.view();
            if (view != null && view.isOpen()) {
                game.follow(minecraft, view);
                var target = minecraft.getMainRenderTarget();
                int fullWidth = fullPictureSize(target.width);
                int fullHeight = fullPictureSize(target.height);
                game.share.follow(view.worldShare(), fullWidth, fullHeight);
                game.ask(minecraft, view, camera);
                // Colour and depth, 4 bytes a pixel each.
                game.lendUploadBuffers(view, 8L * fullWidth * fullHeight);
                game.take(view);
            }
        }
        if (!shaderPack) {
            draw(SOLID_PASS, event);
        }
    }

    /**
     * A shader pack draws the world in passes of its own that cover whatever is drawn into it, so the pictures go over the finished
     * frame instead, without the pack's light and effects. Minecraft's depth is still whole there, so blocks still hide the games.
     */
    private static void drawOverThePack(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getMainRenderTarget().bindWrite(true);
        if (!draw(SOLID_PASS, event)) {
            return;
        }
        draw(BLENDED_PASS, event);
        if (!toldOfThePack) {
            toldOfThePack = true;
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.shader_pack"));
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        toldOfThePack = false;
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

    /** Draws the shown games' pictures and returns whether any showed. */
    private static boolean draw(int drawnPass, RenderLevelStageEvent event) {
        if (shader == null) {
            return false;
        }
        boolean began = false;
        for (ShownGame game : GAMES) {
            if (game == null || !game.shows()) {
                continue;
            }
            if (!began) {
                began = true;
                begin(drawnPass, event);
            }
            gameNearFar.set(game.shownPose.near, game.shownPose.far);
            tanHalfFov.set(game.current.tanHalfFovX, game.current.tanHalfFovY);
            pictureTanMin.set(game.shownPose.tanLeft, game.shownPose.tanBottom);
            pictureTanMax.set(game.shownPose.tanRight, game.shownPose.tanTop);
            game.current.fromViewOf(game.shownPose, PICTURE_TO_VIEW, PICTURE_TO_VIEW_SHIFT);
            pictureToView.set(PICTURE_TO_VIEW);
            pictureToViewShift.set(PICTURE_TO_VIEW_SHIFT[0], PICTURE_TO_VIEW_SHIFT[1], PICTURE_TO_VIEW_SHIFT[2]);
            pictureSize.set(game.shownWidth, game.shownHeight);
            depthIsFloat.set(game.shownDepthIsFloat ? 1 : 0);
            shader.setSampler("ColourSampler", game.shownColour);
            shader.setSampler("DepthSampler", game.shownDepth);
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
        return began;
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
        private final SharedPictures<ViewShared> share;
        private @Nullable EditorTexture colour;
        private @Nullable EditorTexture depth;
        /** The mapped buffers lent to the view link's reader while its pictures come, or null where GL cannot keep them mapped. */
        private @Nullable UploadBuffers uploads;
        /**
         * The VIEW the shown picture answers, or -1 before the first, its textures, whether its depth holds floats, as a shared one
         * does, or the view link's packed bytes, and its size, which may fill only part of them.
         */
        private int shownView = -1;
        private int shownColour;
        private int shownDepth;
        private boolean shownDepthIsFloat;
        private int shownWidth;
        private int shownHeight;
        /** Whether Minecraft's camera sees anything the game draws, as of this frame. */
        private boolean drawing;
        /** The first VIEW after the game came back into view: older pictures do not show. */
        private int firstDrawnView;
        /**
         * The newest VIEW that counts as answered, past the game's own answers: a VIEW that only moves the camera replaces any VIEW the
         * game has not drawn yet, which then never gets its picture.
         */
        private int answeredAtLeast = -1;
        /** One box the game draws in, as {@link ViewPose#pixelsShowing} takes it, the pixels it shows, and the pixels to ask for. */
        private final float[] box = new float[6];
        private final int[] boxRect = new int[4];
        private final int[] rect = new int[4];

        private ShownGame(GameLink.Game game, Placement placement, int slot) {
            this.game = game;
            this.placement = placement;
            this.share = SharedPictures.world(slot);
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

        /**
         * Sends this frame's camera. While nothing the game draws is in view, the VIEW only moves the game's camera, which carries its
         * listener. Otherwise it asks for the pixels that show what the game draws, unless the game has {@link #VIEWS_IN_FLIGHT} VIEWs it
         * has not answered. The full picture reaches {@link #PICTURE_MARGIN} past each side, a whole number of pixels, so its pixels lie
         * on the screen's while the camera is still.
         */
        private void ask(Minecraft minecraft, GameLink.View view, Vec3 camera) {
            current.set(PROJECTION, MODEL_VIEW, camera.x, camera.y, camera.z, placement);
            depthAtInfinity = current.depthAtInfinity;
            depthPerInverseDistance = current.depthPerInverseDistance;
            var target = minecraft.getMainRenderTarget();
            int fullWidth = fullPictureSize(target.width);
            int fullHeight = fullPictureSize(target.height);
            float fullTanY = current.tanHalfFovY * fullHeight / target.height;
            // Godot keeps the field of view on the height and widens it by the picture's aspect.
            float fullTanX = fullTanY * fullWidth / fullHeight;
            if (!inView(view.bounds(), fullWidth, fullHeight, fullTanX, fullTanY)) {
                drawing = false;
                view.send(Messages.encodeView(nextView, 0, 0, current.origin, current.basis, 0, 0, 0, 0, current.near, current.far));
                return;
            }
            if (!drawing) {
                drawing = true;
                firstDrawnView = nextView;
                answeredAtLeast = nextView - 1;
            }
            ViewFrameHead newest = view.pictures().newestMeta();
            int answered = Math.max(Math.max(answeredAtLeast, newest == null ? -1 : newest.view()), view.newestSharedView());
            if (nextView - 1 - answered >= VIEWS_IN_FLIGHT) {
                return;
            }
            ViewPose pose = sent[Math.floorMod(nextView, SENT_POSES)];
            pose.copy(current);
            float tanPerPixelX = 2 * fullTanX / fullWidth;
            float tanPerPixelY = 2 * fullTanY / fullHeight;
            pose.tanLeft = -fullTanX + rect[0] * tanPerPixelX;
            pose.tanBottom = -fullTanY + rect[1] * tanPerPixelY;
            pose.tanRight = -fullTanX + rect[2] * tanPerPixelX;
            pose.tanTop = -fullTanY + rect[3] * tanPerPixelY;
            int width = rect[2] - rect[0];
            int height = rect[3] - rect[1];
            view.send(Messages.encodeView(nextView, width, height, pose.origin, pose.basis, pose.tanLeft, pose.tanRight, pose.tanBottom,
                    pose.tanTop, pose.near, pose.far));
            nextView++;
        }

        /** A picture from before the game went out of view may show what has moved or gone since, so it does not show. */
        private boolean shows() {
            return shownView >= 0 && shownColour != 0 && drawing && shownView >= firstDrawnView;
        }

        /** Puts into {@link #rect} the full picture's pixels that show what the game draws, and returns whether there are any. */
        private boolean inView(@Nullable ViewBounds bounds, int fullWidth, int fullHeight, float fullTanX, float fullTanY) {
            if (bounds == null || bounds.kind() == ViewBounds.EVERYWHERE) {
                rect[0] = 0;
                rect[1] = 0;
                rect[2] = fullWidth;
                rect[3] = fullHeight;
                return true;
            }
            boolean any = false;
            float[] boxes = bounds.boxes();
            for (int at = 0; at < boxes.length; at += 6) {
                System.arraycopy(boxes, at, box, 0, 6);
                if (!current.pixelsShowing(box, fullWidth, fullHeight, fullTanX, fullTanY, PICTURE_PADDING, PICTURE_STEP, boxRect)) {
                    continue;
                }
                if (!any) {
                    any = true;
                    System.arraycopy(boxRect, 0, rect, 0, 4);
                } else {
                    rect[0] = Math.min(rect[0], boxRect[0]);
                    rect[1] = Math.min(rect[1], boxRect[1]);
                    rect[2] = Math.max(rect[2], boxRect[2]);
                    rect[3] = Math.max(rect[3], boxRect[3]);
                }
            }
            return any;
        }

        /** Lends {@code view}'s reader mapped buffers that hold {@code bytes}, and takes back the ones GL is done with. */
        private void lendUploadBuffers(GameLink.View view, long bytes) {
            if (uploads == null) {
                return;
            }
            if (uploads.pictures() != view.pictures()) {
                uploads.free();
                uploads = null;
                return;
            }
            uploads.update(bytes);
        }

        private void freeUploadBuffers() {
            if (uploads != null) {
                uploads.free();
                uploads = null;
            }
        }

        /** Shows the newest picture that came since the last frame, over the view link or in a slot, with the pose it was drawn for. */
        private void take(GameLink.View view) {
            view.pictures().takeNew((picture, head) -> {
                if (head.view() <= shownView) {
                    if (uploads != null) {
                        uploads.unread(picture);
                    }
                    return;
                }
                if (colour == null) {
                    colour = new EditorTexture();
                    depth = new EditorTexture();
                }
                int bytes = head.pictureBytes();
                int buffer = uploads == null ? 0 : uploads.bufferOf(picture);
                if (buffer != 0) {
                    colour.uploadFrom(buffer, 0, head.width(), head.height());
                    depth.uploadFrom(buffer, bytes, head.width(), head.height());
                    uploads.read(picture);
                } else {
                    colour.upload(picture, head.width(), head.height());
                    depth.upload(picture.slice(bytes, bytes), head.width(), head.height());
                    if (uploads == null && UploadBuffers.available()) {
                        // Made only once pictures come over the view link, as a game that shares sends none.
                        uploads = new UploadBuffers(view.pictures());
                    }
                }
                share.show(view.worldShare(), null);
                show(head.view(), colour.getId(), depth.getId(), false, head.width(), head.height());
            });
            ViewShared shared = share.take(view.worldShare());
            if (share.takeShownFreed()) {
                // Nothing shows until the next picture, as the pool of the one shown is gone.
                shownColour = 0;
                shownDepth = 0;
            }
            if (shared == null) {
                return;
            }
            if (shared.view() <= shownView) {
                view.send(Messages.encodeSlotReturn(Messages.POOL_WORLD, shared.generation(), shared.slot()));
                return;
            }
            share.show(view.worldShare(), shared);
            show(shared.view(), share.texture(shared.slot(), 0), share.texture(shared.slot(), 1), true, shared.width(), shared.height());
            freeUploadBuffers();
        }

        private void show(int view, int colourTexture, int depthTexture, boolean depthIsFloat, int width, int height) {
            shownPose.copy(sent[Math.floorMod(view, SENT_POSES)]);
            shownView = view;
            shownColour = colourTexture;
            shownDepth = depthTexture;
            shownDepthIsFloat = depthIsFloat;
            shownWidth = width;
            shownHeight = height;
        }

        private void free() {
            if (colour != null) {
                colour.releaseId();
                depth.releaseId();
            }
            freeUploadBuffers();
            GameLink.View view = game.view();
            share.free(view == null ? null : view.worldShare());
        }
    }
}
