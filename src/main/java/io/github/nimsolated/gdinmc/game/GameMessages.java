package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.Nullable;

/**
 * The game link's messages, shared with the Bridge's {@code game/game_protocol.gd}. The framing is the Bridge connection's, from
 * {@link Messages}, but the numbers and the version are the game link's own: the Game Process is a different program from the
 * Editor Process. {@code bridge/test/game_protocol_examples.txt} pins the bytes for both sides.
 */
public final class GameMessages {

    /** The Bridge and the mod always come from the same jar, so this changes only when a message does, never within a milestone. */
    public static final int GAME_PROTOCOL_VERSION = 1;

    // Game to mod.
    public static final byte HELLO = 1;
    public static final byte MESH = 2;
    public static final byte TEXTURE = 3;
    public static final byte MATERIAL = 4;
    public static final byte OBJECT = 5;
    public static final byte SPRITE = 6;
    public static final byte INSTANCES = 7;
    public static final byte FREE = 8;
    public static final byte TRANSFORMS = 9;

    // Mod to game.
    public static final byte WELCOME = 101;

    /** Bounds what one message can make the mod allocate. A 2048 x 2048 texture is 16 MiB. */
    public static final int MAX_MESSAGE_BYTES = 1 << 26;
    /** Ids index plain arrays, so this bounds those arrays. Each kind has its own ids. */
    public static final int MAX_ID = 1 << 20;
    public static final int MAX_TEXTURE_SIDE = 2048;
    /** Godot's RenderingServer limit. */
    public static final int MAX_SURFACES = 256;

    // FREE kinds.
    public static final int FREE_MESH = 1;
    public static final int FREE_TEXTURE = 2;
    public static final int FREE_MATERIAL = 3;
    public static final int FREE_OBJECT = 4;

    // MATERIAL transparency.
    public static final int OPAQUE = 0;
    public static final int CUTOUT = 1;
    public static final int BLEND = 2;

    // MATERIAL cull, Godot's CullMode numbers.
    public static final int CULL_BACK = 0;
    public static final int CULL_FRONT = 1;
    public static final int CULL_NONE = 2;

    // MATERIAL flags.
    public static final int NEAREST = 1;
    public static final int REPEAT = 2;
    public static final int VERTEX_COLOUR = 4;
    public static final int UNSHADED = 8;

    // INSTANCES flags: what follows each transform in Godot's MultiMesh buffer.
    public static final int INSTANCE_COLOURS = 1;
    public static final int INSTANCE_CUSTOM_DATA = 2;

    /** A transform is basis.x, basis.y, basis.z and origin, columns first. */
    public static final int TRANSFORM_FLOATS = 12;
    private static final int TRANSFORM_ENTRY_BYTES = 4 + TRANSFORM_FLOATS * Float.BYTES;
    private static final int MATERIAL_BYTES = 4 + 16 + 4 + 1 + 4 + 1 + 1 + 16;
    private static final int SPRITE_BYTES = 4 + 4 + 1 + 16 + 16;

    /** The game proves with the session token that GDinMC's editor started it. */
    public record Hello(int protocolVersion, String token) {
    }

    /** A message the reader queues for the render thread. TRANSFORMS is not one: it goes straight into a batch. */
    public sealed interface Message permits Mesh, Texture, Material, GameObject, Sprite, Instances, Free {
    }

    /** One triangle surface: x, y, z per vertex for positions and normals, u, v for UVs, r, g, b, a bytes or none for colours. */
    public record Surface(float[] positions, float[] normals, float[] uvs, byte @Nullable [] colours, int[] indices) {
        public int vertexCount() {
            return positions.length / 3;
        }
    }

    /** A surface the game could not send as triangles has no vertices, so the material ids stay aligned with the surfaces. */
    public record Mesh(int id, Surface[] surfaces) implements Message {
    }

    /** RGBA8, row 0 the top row. */
    public record Texture(int id, int width, int height, byte[] rgba) implements Message {
    }

    /**
     * Albedo is r, g, b, a; uv is scale x, y then offset x, y; texture is -1 for none. Flags are {@link #NEAREST}, {@link #REPEAT},
     * {@link #VERTEX_COLOUR} and {@link #UNSHADED}.
     */
    public record Material(int id, float[] albedo, int texture, int transparency, float alphaThreshold, int cull, int flags,
            float[] uv) implements Message {
    }

    /** An object's whole draw state. Mesh and each material are -1 for none: no mesh draws nothing, no material the default. */
    public record GameObject(int id, int mesh, boolean visible, int[] materials) implements Message {
    }

    /**
     * A sprite object's frame. Texture is -1 for none, which draws nothing. Axis is Godot's Vector3.Axis the quad faces along. Rect
     * is the quad's x, y, width and height on that axis's plane in the sprite's own space, as Godot's SpriteBase3D lays it out; uv
     * puts the frame on the quad as {@link Material#uv()} does, the quad's UVs running from (0, 1) at its first corner to (1, 0).
     */
    public record Sprite(int id, int texture, int axis, float[] rect, float[] uv) implements Message {
    }

    /** A MultiMesh object's instances: {@link #TRANSFORM_FLOATS} each in the same order, and r, g, b, a each or none. */
    public record Instances(int id, float[] transforms, float @Nullable [] colours) implements Message {
        public int count() {
            return transforms.length / TRANSFORM_FLOATS;
        }
    }

    public record Free(int kind, int id) implements Message {
    }

    private GameMessages() {
    }

    public static ByteBuffer encodeHello(Hello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(HELLO, 4 + 2 + token.length);
        message.putInt(hello.protocolVersion()).putShort((short) token.length).put(token);
        return message.flip();
    }

    public static ByteBuffer encodeWelcome() {
        return message(WELCOME, 0).flip();
    }

    /** Reads a HELLO payload, the bytes after the type byte. */
    public static Hello decodeHello(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 6) {
            throw new ProtocolException("The game's HELLO is too short");
        }
        int version = payload.getInt();
        int tokenBytes = Short.toUnsignedInt(payload.getShort());
        if (payload.remaining() != tokenBytes) {
            throw new ProtocolException("The game's HELLO has a token length that does not match the message");
        }
        byte[] token = new byte[tokenBytes];
        payload.get(token);
        return new Hello(version, new String(token, StandardCharsets.UTF_8));
    }

    /** Reads the payload of a message after HELLO other than TRANSFORMS. Any other type ends the link. */
    public static Message decode(byte type, ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        Message message = switch (type) {
            case MESH -> decodeMesh(payload);
            case TEXTURE -> decodeTexture(payload);
            case MATERIAL -> decodeMaterial(payload);
            case OBJECT -> decodeObject(payload);
            case SPRITE -> decodeSprite(payload);
            case INSTANCES -> decodeInstances(payload);
            case FREE -> decodeFree(payload);
            case HELLO -> throw new ProtocolException("The game sent a second HELLO");
            default -> throw new ProtocolException("The game sent message type %d, which this GDinMC does not read".formatted(type));
        };
        if (payload.hasRemaining()) {
            throw new ProtocolException("The game's message type %d has %d bytes past its end".formatted(type, payload.remaining()));
        }
        return message;
    }

    /** Checks a TRANSFORMS payload and returns its entry count, leaving the payload at the first entry. */
    public static int transformCount(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        need(payload, 4, "TRANSFORMS");
        long count = Integer.toUnsignedLong(payload.getInt());
        if (count * TRANSFORM_ENTRY_BYTES != payload.remaining()) {
            throw new ProtocolException("The game's TRANSFORMS count does not match its bytes");
        }
        return (int) count;
    }

    /**
     * Reads the entries after {@link #transformCount} into the caller's arrays, entry {@code i} into {@code ids[at + i]} and its 12
     * floats from {@code values[(at + i) * 12]}, allocating nothing. An id that is not a live object is the store's to ignore.
     */
    public static void decodeTransforms(ByteBuffer payload, int count, int[] ids, float[] values, int at) {
        for (int entry = at; entry < at + count; entry++) {
            ids[entry] = payload.getInt();
            int value = entry * TRANSFORM_FLOATS;
            for (int i = 0; i < TRANSFORM_FLOATS; i++) {
                values[value + i] = payload.getFloat();
            }
        }
    }

    private static Mesh decodeMesh(ByteBuffer payload) throws ProtocolException {
        need(payload, 8, "MESH");
        int id = id(payload, "mesh");
        long surfaceCount = Integer.toUnsignedLong(payload.getInt());
        // Each surface has at least its 9 header bytes.
        need(payload, surfaceCount * 9, "MESH");
        Surface[] surfaces = new Surface[(int) surfaceCount];
        for (int s = 0; s < surfaces.length; s++) {
            need(payload, 9, "MESH");
            long vertices = Integer.toUnsignedLong(payload.getInt());
            long indexCount = Integer.toUnsignedLong(payload.getInt());
            boolean coloured = (payload.get() & 1) != 0;
            need(payload, vertices * (coloured ? 36 : 32) + indexCount * 4, "MESH");
            if (indexCount % 3 != 0) {
                throw new ProtocolException("The game's mesh %d has %d indices, not whole triangles".formatted(id, indexCount));
            }
            float[] positions = floats(payload, (int) vertices * 3);
            float[] normals = floats(payload, (int) vertices * 3);
            float[] uvs = floats(payload, (int) vertices * 2);
            byte[] colours = null;
            if (coloured) {
                colours = new byte[(int) vertices * 4];
                payload.get(colours);
            }
            int[] indices = new int[(int) indexCount];
            payload.asIntBuffer().get(indices);
            payload.position(payload.position() + indices.length * Integer.BYTES);
            for (int index : indices) {
                // A bad index would make the GPU read outside the buffer.
                if (Integer.toUnsignedLong(index) >= vertices) {
                    throw new ProtocolException("The game's mesh %d has an index past its %d vertices".formatted(id, vertices));
                }
            }
            surfaces[s] = new Surface(positions, normals, uvs, colours, indices);
        }
        return new Mesh(id, surfaces);
    }

    private static Texture decodeTexture(ByteBuffer payload) throws ProtocolException {
        need(payload, 8, "TEXTURE");
        int id = id(payload, "texture");
        int width = Short.toUnsignedInt(payload.getShort());
        int height = Short.toUnsignedInt(payload.getShort());
        if (width < 1 || width > MAX_TEXTURE_SIDE || height < 1 || height > MAX_TEXTURE_SIDE) {
            throw new ProtocolException("The game's texture %d is %d by %d, past 1 to %d a side".formatted(id, width, height,
                    MAX_TEXTURE_SIDE));
        }
        if (payload.remaining() != width * height * 4) {
            throw new ProtocolException("The game's texture %d has %d bytes for %d by %d".formatted(id, payload.remaining(), width,
                    height));
        }
        byte[] rgba = new byte[width * height * 4];
        payload.get(rgba);
        return new Texture(id, width, height, rgba);
    }

    private static Material decodeMaterial(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != MATERIAL_BYTES) {
            throw new ProtocolException("The game's MATERIAL is %d bytes, not %d".formatted(payload.remaining(), MATERIAL_BYTES));
        }
        int id = id(payload, "material");
        float[] albedo = floats(payload, 4);
        int texture = reference(payload, "texture");
        int transparency = Byte.toUnsignedInt(payload.get());
        float alphaThreshold = payload.getFloat();
        int cull = Byte.toUnsignedInt(payload.get());
        int flags = Byte.toUnsignedInt(payload.get());
        if (transparency > BLEND || cull > CULL_NONE) {
            throw new ProtocolException("The game's material %d has transparency %d and cull %d".formatted(id, transparency, cull));
        }
        return new Material(id, albedo, texture, transparency, alphaThreshold, cull, flags, floats(payload, 4));
    }

    private static GameObject decodeObject(ByteBuffer payload) throws ProtocolException {
        need(payload, 11, "OBJECT");
        int id = id(payload, "object");
        int mesh = reference(payload, "mesh");
        boolean visible = payload.get() != 0;
        int surfaceCount = Short.toUnsignedInt(payload.getShort());
        if (surfaceCount > MAX_SURFACES) {
            throw new ProtocolException("The game's object %d has %d surfaces, past %d".formatted(id, surfaceCount, MAX_SURFACES));
        }
        if (payload.remaining() != surfaceCount * 4) {
            throw new ProtocolException("The game's OBJECT surface count does not match its bytes");
        }
        int[] materials = new int[surfaceCount];
        for (int s = 0; s < surfaceCount; s++) {
            materials[s] = reference(payload, "material");
        }
        return new GameObject(id, mesh, visible, materials);
    }

    private static Sprite decodeSprite(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != SPRITE_BYTES) {
            throw new ProtocolException("The game's SPRITE is %d bytes, not %d".formatted(payload.remaining(), SPRITE_BYTES));
        }
        int id = id(payload, "object");
        int texture = reference(payload, "texture");
        int axis = Byte.toUnsignedInt(payload.get());
        if (axis > 2) {
            throw new ProtocolException("The game's sprite %d faces along axis %d".formatted(id, axis));
        }
        return new Sprite(id, texture, axis, floats(payload, 4), floats(payload, 4));
    }

    private static Instances decodeInstances(ByteBuffer payload) throws ProtocolException {
        need(payload, 9, "INSTANCES");
        int id = id(payload, "object");
        long count = Integer.toUnsignedLong(payload.getInt());
        int flags = Byte.toUnsignedInt(payload.get());
        if (flags > (INSTANCE_COLOURS | INSTANCE_CUSTOM_DATA)) {
            throw new ProtocolException("The game's instances of object %d have flags %d".formatted(id, flags));
        }
        boolean coloured = (flags & INSTANCE_COLOURS) != 0;
        int skipped = (flags & INSTANCE_CUSTOM_DATA) != 0 ? 4 * Float.BYTES : 0;
        if (count * (TRANSFORM_FLOATS * Float.BYTES + (coloured ? 4 * Float.BYTES : 0) + skipped) != payload.remaining()) {
            throw new ProtocolException("The game's INSTANCES count does not match its bytes");
        }
        float[] transforms = new float[(int) count * TRANSFORM_FLOATS];
        float[] colours = coloured ? new float[(int) count * 4] : null;
        for (int instance = 0; instance < count; instance++) {
            // Godot's MultiMesh buffer holds a transform a row at a time: basis.x.x, basis.y.x, basis.z.x, origin.x, then y, then z.
            for (int row = 0; row < 3; row++) {
                for (int column = 0; column < 4; column++) {
                    transforms[instance * TRANSFORM_FLOATS + column * 3 + row] = payload.getFloat();
                }
            }
            for (int c = 0; colours != null && c < 4; c++) {
                colours[instance * 4 + c] = payload.getFloat();
            }
            // Custom data is only for shaders, which the mod does not run.
            payload.position(payload.position() + skipped);
        }
        return new Instances(id, transforms, colours);
    }

    private static Free decodeFree(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 5) {
            throw new ProtocolException("The game's FREE is %d bytes, not 5".formatted(payload.remaining()));
        }
        int kind = Byte.toUnsignedInt(payload.get());
        if (kind < FREE_MESH || kind > FREE_OBJECT) {
            throw new ProtocolException("The game freed kind %d".formatted(kind));
        }
        return new Free(kind, id(payload, "freed"));
    }

    /** Checked before anything is allocated, so a count cannot make the mod allocate more than the message holds. */
    private static void need(ByteBuffer payload, long bytes, String what) throws ProtocolException {
        if (bytes > payload.remaining()) {
            throw new ProtocolException("The game's %s is shorter than its counts say".formatted(what));
        }
    }

    private static int id(ByteBuffer payload, String kind) throws ProtocolException {
        int id = payload.getInt();
        if (Integer.compareUnsigned(id, MAX_ID) >= 0) {
            throw new ProtocolException("The game sent %s id %s, past %d".formatted(kind, Integer.toUnsignedString(id), MAX_ID));
        }
        return id;
    }

    /** An i32 id that may be -1 for none. */
    private static int reference(ByteBuffer payload, String kind) throws ProtocolException {
        int id = payload.getInt();
        if (id < -1 || id >= MAX_ID) {
            throw new ProtocolException("The game named %s id %d, past %d".formatted(kind, id, MAX_ID));
        }
        return id;
    }

    private static float[] floats(ByteBuffer payload, int count) {
        float[] values = new float[count];
        payload.asFloatBuffer().get(values);
        payload.position(payload.position() + count * Float.BYTES);
        return values;
    }

    private static ByteBuffer message(byte type, int payloadBytes) {
        ByteBuffer message = ByteBuffer.allocate(Messages.HEADER_BYTES + payloadBytes).order(ByteOrder.LITTLE_ENDIAN);
        return message.putInt(1 + payloadBytes).put(type);
    }
}
