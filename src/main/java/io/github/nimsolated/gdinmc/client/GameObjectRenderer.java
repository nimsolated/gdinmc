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
import io.github.nimsolated.gdinmc.game.GameMessages.Material;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.game.GameMessages.Texture;
import io.github.nimsolated.gdinmc.game.GameObjects;
import io.github.nimsolated.gdinmc.game.Placement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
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
import org.lwjgl.system.MemoryUtil;

/**
 * Draws the running game's objects in the world, after the entities, as opaque meshes lit by the world's light where they stand.
 * The one owner of every vertex buffer and texture a game uploads: {@link #clear} frees them all at every ending. Render thread
 * only; the reader thread hands it messages through the game's {@link GameObjects.Inbox}.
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
    /** What Godot draws a surface with when it has no material. */
    private static final Material DEFAULT_MATERIAL = new Material(-1, new float[] {1f, 1f, 1f, 1f}, -1, GameMessages.OPAQUE, 0f,
            GameMessages.CULL_BACK, 0, new float[] {1f, 1f, 0f, 0f});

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
    /** Per texture id, its GL texture, or 0. */
    private static int[] textures = new int[16];
    /** Per texture id, the {@link GameMessages#NEAREST} and {@link GameMessages#REPEAT} flags its GL state holds, or -1. */
    private static int[] sampling = new int[16];
    private static @Nullable Material[] materials = new Material[16];
    private static int openBuffers;
    private static int openTextures;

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
        Arrays.fill(materials, null);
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
        ClientLevel level = Minecraft.getInstance().level;
        if (shader == null || placement == null || level == null || OBJECTS.count() == 0) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        FRUSTUM.set(CLIP.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix()));
        boolean began = false;
        int cull = -1;
        for (int id = 0; id < OBJECTS.capacity(); id++) {
            if (!OBJECTS.draws(id)) {
                continue;
            }
            OBJECTS.bounds(id, BOX);
            placement.boxToWorld(BOX);
            if (!FRUSTUM.testAab((float) (BOX[0] - camera.x), (float) (BOX[1] - camera.y), (float) (BOX[2] - camera.z),
                    (float) (BOX[3] - camera.x), (float) (BOX[4] - camera.y), (float) (BOX[5] - camera.z))) {
                continue;
            }
            if (!began) {
                begin(shader, event);
                began = true;
            }
            if (OBJECTS.light(id) == -1) {
                // New since the last tick.
                OBJECTS.setLight(id, light(level));
            }
            cull = draw(id, camera, cull);
        }
        if (began) {
            end(shader);
        }
    }

    private static void begin(ShaderInstance drawWith, RenderLevelStageEvent event) {
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        // shortcut: blended materials draw opaque here, upgrade when PR 3 draws them in a translucent pass.
        RenderSystem.disableBlend();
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

    /** Draws every surface of one object and returns the cull mode it left set. */
    private static int draw(int id, Vec3 camera, int cull) {
        MODEL.set(PLACE).setTranslation((float) (originX - camera.x), (float) (originY - camera.y), (float) (originZ - camera.z));
        MODEL.mul(OBJECT.set(OBJECTS.transform(id, 0), OBJECTS.transform(id, 1), OBJECTS.transform(id, 2), 0f,
                OBJECTS.transform(id, 3), OBJECTS.transform(id, 4), OBJECTS.transform(id, 5), 0f,
                OBJECTS.transform(id, 6), OBJECTS.transform(id, 7), OBJECTS.transform(id, 8), 0f,
                OBJECTS.transform(id, 9), OBJECTS.transform(id, 10), OBJECTS.transform(id, 11), 1f));
        modelMat.set(MODEL);
        modelMat.upload();
        normalMat.set(MODEL.normal(NORMAL));
        normalMat.upload();
        int light = OBJECTS.light(id);
        lightUv.set(light & 0xFFFF, light >>> 16);
        lightUv.upload();
        VertexBuffer[] surfaces = meshes[OBJECTS.mesh(id)];
        for (int s = 0; s < surfaces.length; s++) {
            if (surfaces[s] == null) {
                continue;
            }
            Material material = material(OBJECTS.material(id, s));
            float[] colour = material.albedo();
            albedo.set(colour[0], colour[1], colour[2], colour[3]);
            albedo.upload();
            alphaCutoff.set(material.transparency() == GameMessages.CUTOUT ? material.alphaThreshold() : 0f);
            alphaCutoff.upload();
            float[] uv = material.uv();
            uvTransform.set(uv[0], uv[1], uv[2], uv[3]);
            uvTransform.upload();
            int texture = material.texture();
            boolean textured = texture >= 0 && texture < textures.length && textures[texture] != 0;
            if (textured) {
                bind(texture, material.flags());
            }
            flags.set(material.flags() | (textured ? TEXTURED : 0));
            flags.upload();
            if (material.cull() != cull) {
                cull = material.cull();
                setCull(cull);
            }
            surfaces[s].bind();
            surfaces[s].draw();
        }
        return cull;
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
                    case GameMessages.FREE_MATERIAL -> {
                        if (free.id() < materials.length) {
                            materials[free.id()] = null;
                        }
                    }
                    default -> {
                    }
                }
            }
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
        Surface[] surfaces = mesh.surfaces();
        VertexBuffer[] buffers = new VertexBuffer[surfaces.length];
        try (ByteBufferBuilder builder = new ByteBufferBuilder(4096)) {
            for (int s = 0; s < surfaces.length; s++) {
                if (surfaces[s].vertexCount() > 0 && surfaces[s].indices().length > 0) {
                    buffers[s] = uploadSurface(surfaces[s], builder);
                    openBuffers++;
                }
            }
        }
        meshes[mesh.id()] = buffers;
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
            GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
            // Row 0 is the top row, as Godot's UV origin is, so no flip.
            GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, texture.width(), texture.height(), GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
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

    private static <T> T[] grow(T[] array, int id) {
        return id < array.length ? array : Arrays.copyOf(array, Math.max(id + 1, array.length * 2));
    }

    private static int[] grow(int[] array, int id) {
        return id < array.length ? array : Arrays.copyOf(array, Math.max(id + 1, array.length * 2));
    }
}
