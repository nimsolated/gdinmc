package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Instances;
import io.github.nimsolated.gdinmc.game.GameMessages.Material;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Sprite;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.game.GameMessages.Texture;
import io.github.nimsolated.gdinmc.game.GameObjects;
import io.github.nimsolated.gdinmc.game.Placement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.FrustumIntersection;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

/**
 * Draws the running game's objects in the world, after the entities, lit by the world's light where they stand: opaque and cut out
 * surfaces first, then blended ones from far to near. The one owner of every vertex buffer and texture a game uploads: {@link #clear}
 * frees them all at every ending. Render thread only; the reader thread hands it messages through the game's
 * {@link GameObjects.Inbox}.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GameObjectRenderer {

    private static final VertexFormat FORMAT = DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL;
    /** Where each element starts in a vertex, in the format's order: position, UV, colour, normal, then a byte of padding. */
    private static final int UV_AT = 12;
    private static final int COLOUR_AT = 20;
    private static final int NORMAL_AT = 24;
    /** A shader flag past the protocol's own: the surface samples its material's texture. */
    private static final int TEXTURED = 16;
    /** Another: the object is a MultiMesh, and each instance takes its placement and colour from the object's instance texture. */
    private static final int INSTANCED = 32;
    /** What Godot draws a surface with when it has no material. */
    private static final Material DEFAULT_MATERIAL = new Material(-1, new float[] {1f, 1f, 1f, 1f}, -1, GameMessages.OPAQUE, 0f,
            GameMessages.CULL_BACK, 0, new float[] {1f, 1f, 0f, 0f});
    /** Every sprite draws this one quad, placed and cropped by uniforms, so a new frame uploads nothing. Faces +Z, top row v 0. */
    private static final Surface QUAD = new Surface(new float[] {0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0},
            new float[] {0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1}, new float[] {0, 1, 1, 1, 1, 0, 0, 0}, null, new int[] {0, 1, 2, 0, 2, 3});

    private static final GameObjects OBJECTS = new GameObjects();
    private static final Consumer<Message> GPU = GameObjectRenderer::upload;

    private static @Nullable ShaderInstance shader;
    private static @Nullable Uniform modelMat;
    private static @Nullable Uniform normalMat;
    private static @Nullable Uniform lightUv;
    private static @Nullable Uniform albedo;
    private static @Nullable Uniform alphaCutoff;
    private static @Nullable Uniform uvTransform;
    private static @Nullable Uniform flags;

    private static GameObjects.@Nullable Inbox inbox;
    private static @Nullable Placement placement;
    /** The placement's origin in the world, kept in double so the camera-relative offset stays exact far from the world's origin. */
    private static double originX;
    private static double originY;
    private static double originZ;

    /** Per mesh id, a buffer per surface, null for a surface with nothing to draw; null for a mesh not live. */
    private static VertexBuffer[][] meshes = new VertexBuffer[16][];
    /** Per mesh id, each surface's index count, which {@link VertexBuffer} keeps to itself and an instanced draw needs. */
    private static int[][] indexCounts = new int[16][];
    /** Per texture id, its GL texture, or 0. */
    private static int[] textures = new int[16];
    /** Per texture id, the {@link GameMessages#NEAREST} and {@link GameMessages#REPEAT} flags its GL state holds, or -1. */
    private static int[] sampling = new int[16];
    private static @Nullable Material[] materials = new Material[16];
    /** {@link #QUAD}, made with a game's first sprite. */
    private static @Nullable VertexBuffer quad;
    /** Per MultiMesh object id, the GL texture with its instances as {@link GameObjects#instanceTexels} lays them out, or 0. */
    private static int[] instanceTextures = new int[16];
    /** Per MultiMesh object id, how many instances its texture holds. */
    private static int[] instanceCounts = new int[16];
    /** Instances on their way to a texture, reused by every MultiMesh; it grows and never shrinks until {@link #clear}. */
    private static @Nullable FloatBuffer instanceFloats;
    private static int openBuffers;
    private static int openTextures;
    /** Draw calls and instances drawn in the last frame, for the client test run. */
    private static int drawCalls;
    private static int instancesDrawn;

    /** Reused every frame. */
    private static final Matrix4f PLACE = new Matrix4f();
    private static final Matrix4f MODEL = new Matrix4f();
    private static final Matrix4f OBJECT = new Matrix4f();
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Matrix3f NORMAL = new Matrix3f();
    private static final FrustumIntersection FRUSTUM = new FrustumIntersection();
    private static final double[] BOX = new double[6];
    private static final float[] FLOATS = new float[16];
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    /**
     * This frame's blended surfaces, each as its distance's bits above its index in the arrays after, so one sort of plain longs
     * orders them far to near and allocates nothing. They grow and never shrink.
     */
    private static long[] blendOrder = new long[64];
    private static int[] blendObject = new int[64];
    private static int[] blendInstance = new int[64];
    private static int[] blendSurface = new int[64];
    private static int blends;
    private static boolean began;
    /** The cull mode set for this frame's draws, or -1 before the first. */
    private static int cull;

    private GameObjectRenderer() {
    }

    static GameObjects objects() {
        return OBJECTS;
    }

    static int openBuffers() {
        return openBuffers;
    }

    static int openTextures() {
        return openTextures;
    }

    static int drawCalls() {
        return drawCalls;
    }

    static int instancesDrawn() {
        return instancesDrawn;
    }

    /** Mod bus. Runs again at every resource reload, when Minecraft has closed the shader before. */
    public static void registerShaders(RegisterShadersEvent event) {
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, "game_object"), FORMAT), GameObjectRenderer::loaded);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the game object shader", e);
        }
    }

    private static void loaded(ShaderInstance loaded) {
        modelMat = uniform(loaded, "ModelMat");
        normalMat = uniform(loaded, "NormalMat");
        lightUv = uniform(loaded, "LightUV");
        albedo = uniform(loaded, "Albedo");
        alphaCutoff = uniform(loaded, "AlphaCutoff");
        uvTransform = uniform(loaded, "UvTransform");
        flags = uniform(loaded, "Flags");
        // Any value makes apply() tell each sampler its unit and clear() unbind it; the draw binds the real textures.
        loaded.setSampler("Sampler0", 0);
        loaded.setSampler("Sampler2", 0);
        loaded.setSampler("InstanceData", 0);
        shader = loaded;
    }

    private static Uniform uniform(ShaderInstance loaded, String name) {
        Uniform uniform = loaded.getUniform(name);
        if (uniform == null) {
            throw new IllegalStateException("The game object shader lost its uniform " + name);
        }
        return uniform;
    }

    /** Starts drawing a new game, after freeing whatever the last one left. */
    static void start(GameObjects.Inbox gameInbox, Placement gamePlacement) {
        clear();
        inbox = gameInbox;
        placement = gamePlacement;
        double[] origin = {0, 0, 0};
        gamePlacement.toWorld(origin);
        originX = origin[0];
        originY = origin[1];
        originZ = origin[2];
        gamePlacement.gameToWorld(FLOATS);
        PLACE.set(FLOATS);
    }

    /** Frees every buffer and texture and forgets every object, at every ending of a game. */
    static void clear() {
        for (int id = 0; id < meshes.length; id++) {
            freeMesh(id);
        }
        for (int id = 0; id < textures.length; id++) {
            freeTexture(id);
        }
        for (int id = 0; id < instanceTextures.length; id++) {
            freeInstances(id);
        }
        MemoryUtil.memFree(instanceFloats);
        instanceFloats = null;
        Arrays.fill(materials, null);
        if (quad != null) {
            quad.close();
            quad = null;
            openBuffers--;
        }
        OBJECTS.clear();
        inbox = null;
        placement = null;
    }

    @SubscribeEvent
    public static void onShuttingDown(GameShuttingDownEvent event) {
        clear();
    }

    /** Finds each object's light once a tick, as Minecraft does for entities, rather than every frame. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (inbox == null || placement == null || level == null) {
            return;
        }
        for (int id = 0; id < OBJECTS.capacity(); id++) {
            if (OBJECTS.draws(id)) {
                OBJECTS.bounds(id, BOX);
                placement.boxToWorld(BOX);
                OBJECTS.setLight(id, light(level));
            }
        }
    }

    /** The light at the centre of {@link #BOX}, or above it if a solid block fills it, so a sunken object is not black. */
    private static int light(ClientLevel level) {
        POS.set((BOX[0] + BOX[3]) / 2, (BOX[1] + BOX[4]) / 2, (BOX[2] + BOX[5]) / 2);
        while (level.getBlockState(POS).isSolidRender(level, POS) && POS.getY() < level.getMaxBuildHeight()) {
            POS.move(Direction.UP);
        }
        return LevelRenderer.getLightColor(level, POS);
    }

    /**
     * After the entities, so the objects are depth tested against the terrain and the entities, and before the translucent blocks
     * and water, which then blend over them.
     */
    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || inbox == null) {
            return;
        }
        inbox.replay(OBJECTS, GPU);
        drawCalls = 0;
        instancesDrawn = 0;
        ClientLevel level = Minecraft.getInstance().level;
        if (shader == null || placement == null || level == null || OBJECTS.count() == 0) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        FRUSTUM.set(CLIP.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix()));
        began = false;
        blends = 0;
        for (int id = 0; id < OBJECTS.capacity(); id++) {
            if (!OBJECTS.draws(id)) {
                continue;
            }
            drawInView(event, id, camera, level);
        }
        if (blends > 0) {
            drawBlended(camera);
        }
        if (began) {
            end(shader);
        }
    }

    /** Draws an object's opaque and cut out surfaces, a MultiMesh's instances at once, if it is in view, and queues its blended ones. */
    private static void drawInView(RenderLevelStageEvent event, int id, Vec3 camera, ClientLevel level) {
        OBJECTS.bounds(id, BOX);
        placement.boxToWorld(BOX);
        if (!FRUSTUM.testAab((float) (BOX[0] - camera.x), (float) (BOX[1] - camera.y), (float) (BOX[2] - camera.z),
                (float) (BOX[3] - camera.x), (float) (BOX[4] - camera.y), (float) (BOX[5] - camera.z))) {
            return;
        }
        if (!began) {
            begin(shader, event);
            began = true;
        }
        if (OBJECTS.light(id) == -1) {
            // New since the last tick.
            OBJECTS.setLight(id, light(level));
        }
        boolean placed = false;
        int surfaces = OBJECTS.sprite(id) != null ? 1 : meshes[OBJECTS.mesh(id)].length;
        for (int s = 0; s < surfaces; s++) {
            if (material(OBJECTS.material(id, s)).transparency() == GameMessages.BLEND) {
                queueBlend(id, s, camera);
            } else {
                if (!placed) {
                    place(id, camera);
                    placed = true;
                }
                drawSurface(id, s);
            }
        }
    }

    /** Takes its distance from {@link #BOX}, the box of what it draws. */
    private static void queueBlend(int id, int surface, Vec3 camera) {
        if (blends == blendOrder.length) {
            blendOrder = Arrays.copyOf(blendOrder, blends * 2);
            blendObject = Arrays.copyOf(blendObject, blends * 2);
            blendSurface = Arrays.copyOf(blendSurface, blends * 2);
        }
        float x = (float) ((BOX[0] + BOX[3]) / 2 - camera.x);
        float y = (float) ((BOX[1] + BOX[4]) / 2 - camera.y);
        float z = (float) ((BOX[2] + BOX[5]) / 2 - camera.z);
        // A distance is never negative, so its bits order as it does; taken from the largest int, the farthest sorts first.
        blendOrder[blends] = (long) (Integer.MAX_VALUE - Float.floatToIntBits(x * x + y * y + z * z)) << 32 | blends;
        blendObject[blends] = id;
        blendSurface[blends] = surface;
        blends++;
    }

    // shortcut: blended surfaces write no depth and draw before Minecraft's water and stained glass, so water or glass behind one
    // draws over it, upgrade by drawing this pass at AFTER_TRANSLUCENT_BLOCKS if games show it.
    private static void drawBlended(Vec3 camera) {
        Arrays.sort(blendOrder, 0, blends);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // They hide nothing behind them, so they test depth but do not write it.
        RenderSystem.depthMask(false);
        for (int i = 0; i < blends; i++) {
            int entry = (int) blendOrder[i];
            place(blendObject[entry], camera);
            drawSurface(blendObject[entry], blendSurface[entry]);
        }
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
    }

    private static void begin(ShaderInstance drawWith, RenderLevelStageEvent event) {
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        // Opaque and cut out surfaces first; drawBlended turns blending on for the rest.
        RenderSystem.disableBlend();
        cull = -1;
        // Not setDefaultUniforms, which allocates every call.
        drawWith.MODEL_VIEW_MATRIX.set(event.getModelViewMatrix());
        drawWith.PROJECTION_MATRIX.set(event.getProjectionMatrix());
        drawWith.FOG_START.set(RenderSystem.getShaderFogStart());
        drawWith.FOG_END.set(RenderSystem.getShaderFogEnd());
        drawWith.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        drawWith.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
        RenderSystem.setupShaderLights(drawWith);
        drawWith.apply();
        RenderSystem.activeTexture(GL13.GL_TEXTURE1);
        RenderSystem.bindTexture(RenderSystem.getShaderTexture(2));
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
    }

    /** Sets the uniforms that place an object and light it. */
    private static void place(int id, Vec3 camera) {
        OBJECTS.placement(id, FLOATS);
        MODEL.set(PLACE).setTranslation((float) (originX - camera.x), (float) (originY - camera.y), (float) (originZ - camera.z));
        MODEL.mul(OBJECT.set(FLOATS[0], FLOATS[1], FLOATS[2], 0f, FLOATS[3], FLOATS[4], FLOATS[5], 0f, FLOATS[6], FLOATS[7], FLOATS[8], 0f,
                FLOATS[9], FLOATS[10], FLOATS[11], 1f));
        modelMat.set(MODEL);
        modelMat.upload();
        normalMat.set(MODEL.normal(NORMAL));
        normalMat.upload();
        int light = OBJECTS.light(id);
        lightUv.set(light & 0xFFFF, light >>> 16);
        lightUv.upload();
    }

    /** Draws one surface of the object {@link #place} placed last. A sprite's one surface is {@link #QUAD} with its frame's texture. */
    private static void drawSurface(int id, int s) {
        Sprite sprite = OBJECTS.sprite(id);
        VertexBuffer buffer = sprite != null ? quad : meshes[OBJECTS.mesh(id)][s];
        Material material = material(OBJECTS.material(id, s));
        int texture = sprite != null ? sprite.texture() : material.texture();
        boolean textured = texture >= 0 && texture < textures.length && textures[texture] != 0;
        // Godot draws no sprite without a texture.
        if (buffer == null || sprite != null && !textured) {
            return;
        }
        float[] colour = material.albedo();
        albedo.set(colour[0], colour[1], colour[2], colour[3]);
        albedo.upload();
        alphaCutoff.set(material.transparency() == GameMessages.CUTOUT ? material.alphaThreshold() : 0f);
        alphaCutoff.upload();
        float[] uv = sprite != null ? sprite.uv() : material.uv();
        uvTransform.set(uv[0], uv[1], uv[2], uv[3]);
        uvTransform.upload();
        if (textured) {
            bind(texture, material.flags());
        }
        boolean instanced = OBJECTS.instanceCount(id) >= 0;
        flags.set(material.flags() | (textured ? TEXTURED : 0) | (instanced ? INSTANCED : 0));
        flags.upload();
        if (material.cull() != cull) {
            cull = material.cull();
            setCull(cull);
        }
        buffer.bind();
        if (instanced) {
            drawInstances(id, s);
        } else {
            buffer.draw();
            instancesDrawn++;
        }
        drawCalls++;
    }

    /** Draws every instance of a MultiMesh's surface, bound last, in one call. */
    private static void drawInstances(int id, int s) {
        RenderSystem.activeTexture(GL13.GL_TEXTURE2);
        RenderSystem.bindTexture(instanceTextures[id]);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        // The buffer's vertex array keeps its own index buffer bound, so this draws what its draw() would, once per instance.
        GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, indexCounts[OBJECTS.mesh(id)][s], GL11.GL_UNSIGNED_INT, 0L, instanceCounts[id]);
        instancesDrawn += instanceCounts[id];
    }

    private static Material material(int id) {
        Material material = id >= 0 && id < materials.length ? materials[id] : null;
        return material != null ? material : DEFAULT_MATERIAL;
    }

    // shortcut: sampling state lives on each texture, so two materials sharing a texture with different sampling set it at each
    // switch, upgrade to GL sampler objects if a game does that a lot.
    private static void bind(int texture, int materialFlags) {
        RenderSystem.bindTexture(textures[texture]);
        int wanted = materialFlags & (GameMessages.NEAREST | GameMessages.REPEAT);
        if (sampling[texture] == wanted) {
            return;
        }
        sampling[texture] = wanted;
        int filter = (wanted & GameMessages.NEAREST) != 0 ? GL11.GL_NEAREST : GL11.GL_LINEAR;
        int wrap = (wanted & GameMessages.REPEAT) != 0 ? GL11.GL_REPEAT : GL12.GL_CLAMP_TO_EDGE;
        RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, wrap);
        RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, wrap);
    }

    // shortcut: an object scaled by a negative amount turns its triangles inside out and culls the wrong side, upgrade by flipping
    // the cull face when the model matrix's determinant is negative.
    private static void setCull(int mode) {
        if (mode == GameMessages.CULL_NONE) {
            RenderSystem.disableCull();
        } else {
            RenderSystem.enableCull();
            // RenderSystem has no cull face setter; end() puts back the GL_BACK the rest of Minecraft assumes.
            GL11.glCullFace(mode == GameMessages.CULL_FRONT ? GL11.GL_FRONT : GL11.GL_BACK);
        }
    }

    private static void end(ShaderInstance drawnWith) {
        drawnWith.clear();
        VertexBuffer.unbind();
        RenderSystem.enableCull();
        GL11.glCullFace(GL11.GL_BACK);
        Minecraft.getInstance().gameRenderer.lightTexture().turnOffLightLayer();
    }

    /** Gives one of the game's rare messages its GPU side, right after {@link #OBJECTS} has taken it. */
    private static void upload(Message message) {
        switch (message) {
            case Mesh mesh -> uploadMesh(mesh);
            case Texture texture -> uploadTexture(texture);
            case Material material -> {
                materials = grow(materials, material.id());
                materials[material.id()] = material;
            }
            case Free free -> {
                switch (free.kind()) {
                    case GameMessages.FREE_MESH -> freeMesh(free.id());
                    case GameMessages.FREE_TEXTURE -> freeTexture(free.id());
                    case GameMessages.FREE_OBJECT -> freeInstances(free.id());
                    case GameMessages.FREE_MATERIAL -> {
                        if (free.id() < materials.length) {
                            materials[free.id()] = null;
                        }
                    }
                    default -> {
                    }
                }
            }
            case Sprite sprite -> {
                if (quad == null) {
                    try (ByteBufferBuilder builder = new ByteBufferBuilder(256)) {
                        quad = uploadSurface(QUAD, builder);
                    }
                    openBuffers++;
                }
            }
            case Instances instances -> uploadInstances(instances);
            // Only the store and the Owner's collision need these.
            case GameObject object -> {
            }
            case Body body -> {
            }
        }
    }

    private static void uploadMesh(Mesh mesh) {
        freeMesh(mesh.id());
        meshes = grow(meshes, mesh.id());
        indexCounts = grow(indexCounts, mesh.id());
        Surface[] surfaces = mesh.surfaces();
        VertexBuffer[] buffers = new VertexBuffer[surfaces.length];
        int[] counts = new int[surfaces.length];
        try (ByteBufferBuilder builder = new ByteBufferBuilder(4096)) {
            for (int s = 0; s < surfaces.length; s++) {
                if (surfaces[s].vertexCount() > 0 && surfaces[s].indices().length > 0) {
                    buffers[s] = uploadSurface(surfaces[s], builder);
                    counts[s] = surfaces[s].indices().length;
                    openBuffers++;
                }
            }
        }
        meshes[mesh.id()] = buffers;
        indexCounts[mesh.id()] = counts;
    }

    // shortcut: VertexBuffer.upload grows Minecraft's shared sequential index buffer to each surface's index count before our own
    // index buffer replaces it, upgrade if a game's largest surface makes that buffer's memory matter.
    private static VertexBuffer uploadSurface(Surface surface, ByteBufferBuilder builder) {
        int vertices = surface.vertexCount();
        float[] positions = surface.positions();
        float[] normals = surface.normals();
        float[] uvs = surface.uvs();
        byte[] colours = surface.colours();
        long at = builder.reserve(vertices * FORMAT.getVertexSize());
        for (int v = 0; v < vertices; v++, at += FORMAT.getVertexSize()) {
            MemoryUtil.memPutFloat(at, positions[v * 3]);
            MemoryUtil.memPutFloat(at + 4, positions[v * 3 + 1]);
            MemoryUtil.memPutFloat(at + 8, positions[v * 3 + 2]);
            MemoryUtil.memPutFloat(at + UV_AT, uvs[v * 2]);
            MemoryUtil.memPutFloat(at + UV_AT + 4, uvs[v * 2 + 1]);
            for (int c = 0; c < 4; c++) {
                MemoryUtil.memPutByte(at + COLOUR_AT + c, colours != null ? colours[v * 4 + c] : (byte) 0xFF);
            }
            for (int n = 0; n < 3; n++) {
                MemoryUtil.memPutByte(at + NORMAL_AT + n, (byte) (int) (Mth.clamp(normals[v * 3 + n], -1f, 1f) * 127f));
            }
            MemoryUtil.memPutByte(at + NORMAL_AT + 3, (byte) 0);
        }
        ByteBufferBuilder.Result vertexData = builder.build();
        int[] indices = surface.indices();
        long index = builder.reserve(indices.length * Integer.BYTES);
        for (int i = 0; i < indices.length; i++) {
            MemoryUtil.memPutInt(index + (long) i * Integer.BYTES, indices[i]);
        }
        ByteBufferBuilder.Result indexData = builder.build();
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        // Both uploads close their data, which hands the builder's memory back for the next surface.
        buffer.upload(new MeshData(vertexData, new MeshData.DrawState(FORMAT, vertices, indices.length, VertexFormat.Mode.TRIANGLES,
                VertexFormat.IndexType.INT)));
        buffer.uploadIndexBuffer(indexData);
        VertexBuffer.unbind();
        return buffer;
    }

    // shortcut: no mipmaps, so a texture far away shimmers, upgrade when a game's textures show it.
    private static void uploadTexture(Texture texture) {
        freeTexture(texture.id());
        textures = grow(textures, texture.id());
        sampling = grow(sampling, texture.id());
        int id = TextureUtil.generateTextureId();
        openTextures++;
        textures[texture.id()] = id;
        sampling[texture.id()] = -1;
        TextureUtil.prepareImage(id, 0, texture.width(), texture.height());
        ByteBuffer pixels = MemoryUtil.memAlloc(texture.rgba().length);
        try {
            pixels.put(texture.rgba()).flip();
            unpackWhole();
            // Row 0 is the top row, as Godot's UV origin is, so no flip.
            GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, texture.width(), texture.height(), GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    // shortcut: a MultiMesh draws only as many instances as GL_MAX_TEXTURE_SIZE rows of 256 hold, which is all an INSTANCES can carry
    // where 8192 rows fit, upgrade to a buffer texture if an older GPU shows it.
    /** Puts a MultiMesh's instances into its texture, sized anew only when they need another number of rows. */
    private static void uploadInstances(Instances instances) {
        int id = instances.id();
        if (!OBJECTS.live(id)) {
            return;
        }
        instanceTextures = grow(instanceTextures, id);
        instanceCounts = grow(instanceCounts, id);
        int count = Math.min(instances.count(), RenderSystem.maxSupportedTextureSize() * GameObjects.INSTANCES_PER_ROW);
        int rows = rows(count);
        if (rows == 0) {
            freeInstances(id);
            return;
        }
        int floats = rows * GameObjects.INSTANCE_TEXTURE_WIDTH * 4;
        if (instanceFloats == null || instanceFloats.capacity() < floats) {
            MemoryUtil.memFree(instanceFloats);
            instanceFloats = MemoryUtil.memAllocFloat(floats);
        }
        // The floats past the last instance are left from before; the shader never reads them.
        GameObjects.instanceTexels(instances, count, instanceFloats);
        if (instanceTextures[id] == 0) {
            instanceTextures[id] = TextureUtil.generateTextureId();
            openTextures++;
        }
        RenderSystem.bindTexture(instanceTextures[id]);
        // A new texture holds no instances, so it is sized here too.
        if (rows(instanceCounts[id]) != rows) {
            // texelFetch reads level 0 only, but a texture whose filter wants the mipmaps it lacks reads as zeros.
            RenderSystem.texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GlStateManager._texImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, GameObjects.INSTANCE_TEXTURE_WIDTH, rows, 0, GL11.GL_RGBA,
                    GL11.GL_FLOAT, null);
        }
        unpackWhole();
        GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, GameObjects.INSTANCE_TEXTURE_WIDTH, rows, GL11.GL_RGBA, GL11.GL_FLOAT,
                MemoryUtil.memAddress(instanceFloats));
        instanceCounts[id] = count;
    }

    private static int rows(int instances) {
        return (instances + GameObjects.INSTANCES_PER_ROW - 1) / GameObjects.INSTANCES_PER_ROW;
    }

    /** Sets the unpack state an upload of whole, tightly packed rows needs, whatever Minecraft left. */
    private static void unpackWhole() {
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
    }

    private static void freeMesh(int id) {
        if (id >= meshes.length || meshes[id] == null) {
            return;
        }
        for (VertexBuffer buffer : meshes[id]) {
            if (buffer != null) {
                buffer.close();
                openBuffers--;
            }
        }
        meshes[id] = null;
    }

    private static void freeTexture(int id) {
        if (id >= textures.length || textures[id] == 0) {
            return;
        }
        TextureUtil.releaseTextureId(textures[id]);
        openTextures--;
        textures[id] = 0;
    }

    private static void freeInstances(int id) {
        if (id >= instanceTextures.length || instanceTextures[id] == 0) {
            return;
        }
        TextureUtil.releaseTextureId(instanceTextures[id]);
        openTextures--;
        instanceTextures[id] = 0;
        instanceCounts[id] = 0;
    }

    private static <T> T[] grow(T[] array, int id) {
        return id < array.length ? array : Arrays.copyOf(array, Math.max(id + 1, array.length * 2));
    }

    private static int[] grow(int[] array, int id) {
        return id < array.length ? array : Arrays.copyOf(array, Math.max(id + 1, array.length * 2));
    }
}
