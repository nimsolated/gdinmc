package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * The game link's messages, shared with the Bridge's {@code game/game_protocol.gd}. The framing is the Bridge connection's, from
 * {@link Messages}, but the numbers and the version are the game link's own: the Game Process is a different program from the
 * Editor Process. {@code bridge/test/game_protocol_examples.txt} pins the bytes for both sides.
 */
public final class GameMessages {

    /** The Bridge and the mod always come from the same jar, so this changes only when a message does, never within a milestone. */
    public static final int GAME_PROTOCOL_VERSION = 6;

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
    public static final byte BLOCK_REGIONS = 10;
    public static final byte BODY = 11;
    public static final byte POINTS = 12;
    public static final byte QUERY = 13;
    /** The first message of a game's second connection, its view link, which carries its pictures. */
    public static final byte VIEW_HELLO = 14;

    // Mod to game.
    public static final byte WELCOME = 101;
    public static final byte BLOCK_SHAPES = 102;
    public static final byte BLOCK_CELLS = 103;
    public static final byte OWNER = 104;
    public static final byte STRINGS = 105;
    public static final byte WORLD = 106;
    public static final byte ENTITIES = 107;
    public static final byte ANSWER = 108;
    public static final byte PLACEMENT = 109;

    // ENTITIES' groups, by their bit in an entry's mask. An entry's groups follow its mask in bit order. GONE comes alone.
    public static final int SPAWN = 1;
    public static final int GONE = 1 << 1;
    public static final int MOVE = 1 << 2;
    public static final int STATE = 1 << 3;
    public static final int LINKS = 1 << 4;
    public static final int NAME = 1 << 5;
    public static final int LIVING = 1 << 6;
    public static final int EQUIPMENT = 1 << 7;
    public static final int ATTRIBUTES = 1 << 8;
    public static final int PLAYER = 1 << 9;
    public static final int INVENTORY = 1 << 10;
    public static final int STACK = 1 << 11;
    /** A living entity's effects from the server, each its id, amplifier and the game time it ends at, -1 for never. */
    public static final int EFFECTS = 1 << 12;
    /** A mob's target from the server, -1 for none. */
    public static final int TARGET = 1 << 13;

    /** EQUIPMENT's slots, each by its bit: main hand, off hand, head, chest, legs and feet. */
    public static final int EQUIPMENT_SLOTS = 6;
    /** INVENTORY's slots, the hotbar's nine first. */
    public static final int INVENTORY_SLOTS = 36;

    // SPAWN's kinds, the nearest of these classes the entity extends.
    public static final int KIND_ENTITY = 0;
    public static final int KIND_LIVING = 1;
    public static final int KIND_PLAYER = 2;
    public static final int KIND_ITEM = 3;

    // STATE's flags.
    public static final int FLAG_ON_GROUND = 1;
    public static final int FLAG_SPRINTING = 1 << 1;
    public static final int FLAG_INVISIBLE = 1 << 2;
    public static final int FLAG_GLOWING = 1 << 3;
    public static final int FLAG_BURNING = 1 << 4;
    public static final int FLAG_FREEZING = 1 << 5;
    public static final int FLAG_IN_WATER = 1 << 6;
    public static final int FLAG_IN_LAVA = 1 << 7;
    public static final int FLAG_BABY = 1 << 8;
    public static final int FLAG_OWNER = 1 << 9;
    public static final int FLAG_NEAR = 1 << 10;
    public static final int FLAG_DEAD = 1 << 11;

    /** WORLD's flag for a server that sends its values: effects, every attribute, targets, and other players' when it lets them. */
    public static final int WORLD_SERVER_VALUES = 1 << 1;

    // PLAYER's known: whether hunger, saturation and XP are known, and whether the selected slot is.
    public static final int KNOWN_STATS = 1;
    public static final int KNOWN_SLOT = 2;

    /** [P] The mod starts a new ENTITIES or STRINGS past this many bytes, far below the 2 MiB the game takes in one message. */
    public static final int SPLIT_BYTES = 256 << 10;
    /** A text's byte count is a u16. */
    public static final int MAX_TEXT_BYTES = 0xFFFF;
    /**
     * [P] A name sent inline, an entity's, a player's or an item's, is cut to this many UTF-8 bytes. Another player's items reach
     * the Owner's client too, so a name made by command must not make an entry too big for the game. An anvil allows 50
     * characters, at most 150 bytes.
     * <p>
     * With it, the largest ENTITIES entry is a player's first, with every group full: 8 for the id and mask, SPAWN 22, MOVE 36,
     * STATE 18, LINKS 9 + 4 x 255 passengers, NAME 5 + 2 x 256, LIVING 17, EQUIPMENT 1 + 6 items, ATTRIBUTES 2 + 12 x 1024,
     * PLAYER 24 + 256, INVENTORY 1 + 36 x (1 + an item), and EFFECTS 2 + 9 x 1024. A player has no TARGET, and a mob, which has,
     * has no PLAYER or INVENTORY. The largest item is 21 + 256 + 8 x 255 enchantments + 20 x 255 modifiers = 7417 bytes, so the
     * entry is at most 334,987 bytes. A message ends after the entry that passes {@link #SPLIT_BYTES}, so it stays under
     * 262,144 + 334,987 = 597,131 bytes, below the 2 MiB that the game's {@code game_connection.gd} takes in one message.
     */
    public static final int MAX_NAME_BYTES = 256;

    // QUERY and ANSWER kinds: what the game asks about a point in its space.
    public static final int QUERY_BLOCK = 1;
    public static final int QUERY_BIOME = 2;
    public static final int QUERY_LIGHT = 3;
    /** Not about a point: the server's saved data of the entity with the network id the query names. */
    public static final int QUERY_SAVED_DATA = 4;
    /**
     * {@link #decodeQuery} writes a query as its request, its kind, then x, y and z as float bits, or for saved data the entity's id
     * and two zeros.
     */
    public static final int QUERY_INTS = 5;
    private static final int QUERY_BYTES = 4 + 1 + 3 * Float.BYTES;
    private static final int SAVED_DATA_QUERY_BYTES = 4 + 1 + 4;
    private static final int[] NO_VALUES = {};
    private static final int WORLD_BYTES = 4 + 1 + 4 + 4 + 4 + 4 + 4;
    private static final int PLACEMENT_BYTES = 3 * 4 + 3 * Float.BYTES + 1;

    /** A region is min x, y, z then max x, y, z in whole cells, the max past the last cell. */
    public static final int REGION_INTS = 6;
    /** A cell is x, y, z then its shape id, or -1 for no block. */
    public static final int CELL_INTS = 4;
    /** BLOCK_CELLS's shape id for a cell that holds no block any more. */
    public static final int NO_BLOCK = -1;
    private static final int OWNER_BYTES = 1 + 9 * Float.BYTES;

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

    // SPRITE billboard modes, Godot's BillboardMode numbers.
    public static final int BILLBOARD_DISABLED = 0;
    public static final int BILLBOARD_ENABLED = 1;
    public static final int BILLBOARD_FIXED_Y = 2;

    // INSTANCES flags: what follows each transform in Godot's MultiMesh buffer.
    public static final int INSTANCE_COLOURS = 1;
    public static final int INSTANCE_CUSTOM_DATA = 2;

    /** A transform is basis.x, basis.y, basis.z and origin, columns first. */
    public static final int TRANSFORM_FLOATS = 12;

    // BODY shape types. Each holds Godot's own values: a box's size, a sphere's radius, a capsule's and a cylinder's radius then
    // height, a hull's points, triangles as 3 points each (a HeightMapShape3D comes as triangles), and a plane's normal then distance.
    public static final int SHAPE_BOX = 1;
    public static final int SHAPE_SPHERE = 2;
    public static final int SHAPE_CAPSULE = 3;
    public static final int SHAPE_CYLINDER = 4;
    public static final int SHAPE_HULL = 5;
    public static final int SHAPE_TRIANGLES = 6;
    public static final int SHAPE_PLANE = 7;
    /** BODY's flag for a RigidBody3D that is not frozen. */
    public static final int MOVING_RIGID_BODY = 1;
    /** A shape's type, transform and value count. */
    private static final int SHAPE_HEADER_BYTES = 1 + TRANSFORM_FLOATS * Float.BYTES + 4;
    private static final int TRANSFORM_ENTRY_BYTES = 4 + TRANSFORM_FLOATS * Float.BYTES;
    private static final int MATERIAL_BYTES = 4 + 16 + 4 + 1 + 4 + 1 + 1 + 16;
    private static final int SPRITE_BYTES = 4 + 4 + 1 + 16 + 16 + 1;

    /** The game proves with the session token that GDinMC's editor started it. */
    public record Hello(int protocolVersion, String token) {
    }

    /**
     * A view link's start: the session token, the game it belongs to as its WELCOME named it, and the game's window, a native handle
     * as the editor's HELLO gives one, and process.
     */
    public record ViewHello(String token, int game, long window, long process) {
    }

    /** A message the reader queues for the render thread. TRANSFORMS and POINTS are not: they go straight into a batch. */
    public sealed interface Message permits Mesh, Texture, Material, GameObject, Sprite, Instances, Free, Body {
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
     * Billboard is {@link #BILLBOARD_DISABLED}, {@link #BILLBOARD_ENABLED} or {@link #BILLBOARD_FIXED_Y}.
     */
    public record Sprite(int id, int texture, int axis, float[] rect, float[] uv, int billboard) implements Message {
    }

    /** A MultiMesh object's instances: {@link #TRANSFORM_FLOATS} each in the same order, and r, g, b, a each or none. */
    public record Instances(int id, float[] transforms, float @Nullable [] colours) implements Message {
        public int count() {
            return transforms.length / TRANSFORM_FLOATS;
        }
    }

    public record Free(int kind, int id) implements Message {
    }

    /** One shape of a body: a {@code SHAPE_} type, its place in the body as a transform, and its values. */
    public record BodyShape(int type, float[] transform, float[] values) {
    }

    /**
     * A collision object's whole shape set, sent again when it changes. Its transform rides in TRANSFORMS as an object's does. The
     * mask is its collision mask; flags are {@link #MOVING_RIGID_BODY}.
     */
    public record Body(int id, int mask, int flags, BodyShape[] shapes) implements Message {
    }

    private GameMessages() {
    }

    public static ByteBuffer encodeHello(Hello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(HELLO, 4 + 2 + token.length);
        message.putInt(hello.protocolVersion()).putShort((short) token.length).put(token);
        return message.flip();
    }

    /** {@code game} names the game, so its view link can say whose it is. */
    public static ByteBuffer encodeWelcome(int game) {
        return message(WELCOME, 4).putInt(game).flip();
    }

    public static ByteBuffer encodeViewHello(ViewHello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(VIEW_HELLO, 2 + token.length + 4 + 8 + 4);
        message.putShort((short) token.length).put(token).putInt(hello.game()).putLong(hello.window()).putInt((int) hello.process());
        return message.flip();
    }

    /** Reads a VIEW_HELLO payload, the bytes after the type byte. */
    public static ViewHello decodeViewHello(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 2) {
            throw new ProtocolException("The game's VIEW_HELLO is too short");
        }
        int tokenBytes = Short.toUnsignedInt(payload.getShort());
        if (payload.remaining() != tokenBytes + 4 + 8 + 4) {
            throw new ProtocolException("The game's VIEW_HELLO has a token length that does not match the message");
        }
        byte[] token = new byte[tokenBytes];
        payload.get(token);
        return new ViewHello(new String(token, StandardCharsets.UTF_8), payload.getInt(), payload.getLong(),
                Integer.toUnsignedLong(payload.getInt()));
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
            case BODY -> decodeBody(payload);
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

    /**
     * Reads a POINTS payload's object id, leaving the payload at its count for {@link #pointCount}. A POINTS holds where each vertex
     * of the object's mesh's first surface is, in the game's space, in the surface's vertex order.
     */
    public static int pointsObject(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        need(payload, 8, "POINTS");
        return id(payload, "object");
    }

    /** Checks the rest of a POINTS payload and returns its point count, leaving the payload at the first point. */
    public static int pointCount(ByteBuffer payload) throws ProtocolException {
        long count = Integer.toUnsignedLong(payload.getInt());
        if (count * 3 * Float.BYTES != payload.remaining()) {
            throw new ProtocolException("The game's POINTS count does not match its bytes");
        }
        return (int) count;
    }

    /** Reads the points after {@link #pointCount} into {@code xyz}, x, y, z each, allocating nothing. */
    public static void decodePoints(ByteBuffer payload, int count, float[] xyz) {
        for (int i = 0; i < count * 3; i++) {
            xyz[i] = payload.getFloat();
        }
    }

    /** Checks a BLOCK_REGIONS payload and returns its region count, leaving the payload at the first region. */
    public static int regionCount(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        need(payload, 4, "BLOCK_REGIONS");
        long count = Integer.toUnsignedLong(payload.getInt());
        if (count * REGION_INTS * Integer.BYTES != payload.remaining()) {
            throw new ProtocolException("The game's BLOCK_REGIONS count does not match its bytes");
        }
        return (int) count;
    }

    /** Reads the regions after {@link #regionCount} into {@code regions}, 6 ints each, allocating nothing. */
    public static void decodeRegions(ByteBuffer payload, int count, int[] regions) {
        for (int i = 0; i < count * REGION_INTS; i++) {
            regions[i] = payload.getInt();
        }
    }

    /** A BLOCK_SHAPES message for the shapes from id {@code from} on: per shape its id, its box count and its boxes as floats. */
    public static ByteBuffer encodeBlockShapes(List<double[]> shapes, int from) {
        int bytes = 4;
        for (int id = from; id < shapes.size(); id++) {
            bytes += 4 + 2 + shapes.get(id).length * Float.BYTES;
        }
        ByteBuffer message = message(BLOCK_SHAPES, bytes).putInt(shapes.size() - from);
        for (int id = from; id < shapes.size(); id++) {
            double[] boxes = shapes.get(id);
            message.putInt(id).putShort((short) (boxes.length / 6));
            for (double value : boxes) {
                message.putFloat((float) value);
            }
        }
        return message.flip();
    }

    /**
     * A BLOCK_CELLS message for the first {@code count} cells of {@code cells}, written into {@code reuse} when it is big enough,
     * so a tick that sends cells allocates nothing once the buffer has grown. Returns the message, ready to send.
     */
    public static ByteBuffer encodeBlockCells(ByteBuffer reuse, int[] cells, int count) {
        ByteBuffer message = message(reuse, BLOCK_CELLS, 4 + count * CELL_INTS * Integer.BYTES).putInt(count);
        for (int i = 0; i < count * CELL_INTS; i++) {
            message.putInt(cells[i]);
        }
        return message.flip();
    }

    /**
     * An OWNER message, written into {@code reuse} when it is big enough: whether the Owner is in the game, its box there, and the lead
     * position x, y, z its body moves to, the box's centre but while the Owner pushes a moving rigid body.
     */
    public static ByteBuffer encodeOwner(ByteBuffer reuse, boolean present, double[] box, double[] lead) {
        ByteBuffer message = message(reuse, OWNER, OWNER_BYTES).put((byte) (present ? 1 : 0));
        for (double value : box) {
            message.putFloat((float) value);
        }
        for (double value : lead) {
            message.putFloat((float) value);
        }
        return message.flip();
    }

    /**
     * Reads a QUERY payload of a block, a biome, a light or saved data into {@code into} from {@code at}, {@link #QUERY_INTS} ints,
     * allocating nothing. Any other kind ends the link.
     */
    public static void decodeQuery(ByteBuffer payload, int[] into, int at) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        need(payload, 5, "QUERY");
        int kind = Byte.toUnsignedInt(payload.get(payload.position() + 4));
        if (kind < QUERY_BLOCK || kind > QUERY_SAVED_DATA) {
            throw new ProtocolException("The game asked a query of kind %d".formatted(kind));
        }
        int bytes = kind == QUERY_SAVED_DATA ? SAVED_DATA_QUERY_BYTES : QUERY_BYTES;
        if (payload.remaining() != bytes) {
            throw new ProtocolException("The game's QUERY is %d bytes, not %d".formatted(payload.remaining(), bytes));
        }
        into[at] = payload.getInt();
        into[at + 1] = Byte.toUnsignedInt(payload.get());
        for (int i = 2; i < QUERY_INTS; i++) {
            into[at + i] = payload.hasRemaining() ? payload.getInt() : 0;
        }
    }

    /**
     * STRINGS messages of {@code texts} from index {@code from} on, each text as a u16 byte count and UTF-8, back to back in index
     * order. A message ends after the text that takes its texts past {@link #SPLIT_BYTES}, so it holds at most 262,144 + 2 + 65,535
     * bytes of texts and its 13-byte header, 327,694 bytes, below the 2 MiB that the game's {@code game_connection.gd} takes in one
     * message. The game numbers texts in the order they arrive, so the split keeps every index.
     */
    public static ByteBuffer encodeStrings(List<String> texts, int from) {
        byte[][] utf8 = new byte[texts.size() - from][];
        int bytes = 0;
        for (int i = 0; i < utf8.length; i++) {
            utf8[i] = cut(texts.get(from + i).getBytes(StandardCharsets.UTF_8), MAX_TEXT_BYTES);
            bytes += 2 + utf8[i].length;
        }
        // Every message but the last holds more than SPLIT_BYTES of texts, so there are at most bytes / SPLIT_BYTES + 1 headers.
        ByteBuffer out = ByteBuffer.allocate(bytes + (bytes / SPLIT_BYTES + 1) * (Messages.HEADER_BYTES + 8)).order(ByteOrder.LITTLE_ENDIAN);
        int next = 0;
        do {
            int start = out.position();
            out.putInt(0).put(STRINGS).putInt(from + next).putInt(0);
            int first = next;
            int textsStart = out.position();
            while (next < utf8.length && out.position() - textsStart <= SPLIT_BYTES) {
                out.putShort((short) utf8[next].length).put(utf8[next]);
                next++;
            }
            out.putInt(start, out.position() - start - Messages.LENGTH_BYTES).putInt(start + Messages.HEADER_BYTES + 4, next - first);
        } while (next < utf8.length);
        return out.flip();
    }

    /** {@code name} as UTF-8, cut to {@link #MAX_NAME_BYTES}, for a name sent inline. */
    public static byte[] nameBytes(String name) {
        return cut(name.getBytes(StandardCharsets.UTF_8), MAX_NAME_BYTES);
    }

    /** {@code utf8}, or its first {@code max} bytes or fewer, cut at a whole character so it stays valid UTF-8. */
    public static byte[] cut(byte[] utf8, int max) {
        if (utf8.length <= max) {
            return utf8;
        }
        int end = max;
        // A byte 10xxxxxx continues a character, so the cut moves back to a character's first byte.
        while ((utf8[end] & 0xC0) == 0x80) {
            end--;
        }
        return Arrays.copyOf(utf8, end);
    }

    /** A WORLD message, written into {@code reuse} when it is big enough. The dimension is a string index. */
    public static ByteBuffer encodeWorld(ByteBuffer reuse, int tick, int flags, int timeOfDay, int day, float rain, float thunder,
            int dimension) {
        return message(reuse, WORLD, WORLD_BYTES).putInt(tick).put((byte) flags).putInt(timeOfDay).putInt(day).putFloat(rain)
                .putFloat(thunder).putInt(dimension).flip();
    }

    /**
     * A PLACEMENT message, which the game gets before any block: the world's block corner x, y, z its cells count from, where that
     * corner sits in the game's space, and the Owner's facing in quarter turns.
     */
    public static ByteBuffer encodePlacement(int[] corner, double[] cellOrigin, int turns) {
        ByteBuffer message = message(PLACEMENT, PLACEMENT_BYTES).putInt(corner[0]).putInt(corner[1]).putInt(corner[2]);
        for (double value : cellOrigin) {
            message.putFloat((float) value);
        }
        return message.put((byte) turns).flip();
    }

    /**
     * Appends an ANSWER to request {@code request} of {@code kind} to the messages in {@code into}, which is in write mode, and returns
     * {@code into}, or a bigger copy when it had no room. {@code values} holds the first {@code count} values: none for not found;
     * for a block its id, then key and value per state property; for a biome its id; for light block light, then sky light.
     */
    public static ByteBuffer appendAnswer(ByteBuffer into, int request, int kind, int[] values, int count) {
        int found = count == 0 ? 0 : switch (kind) {
            case QUERY_BLOCK -> 4 + 1 + (count - 1) * 4;
            case QUERY_BIOME -> 4;
            default -> 2;
        };
        int bytes = Messages.HEADER_BYTES + 4 + 1 + 1 + found;
        if (into.remaining() < bytes) {
            into = ByteBuffer.allocate(Math.max(into.capacity() * 2, into.position() + bytes)).put(into.flip());
        }
        into.order(ByteOrder.LITTLE_ENDIAN).putInt(bytes - Messages.LENGTH_BYTES).put(ANSWER).putInt(request).put((byte) kind)
                .put((byte) (count == 0 ? 0 : 1));
        if (count == 0) {
            return into;
        }
        switch (kind) {
            case QUERY_BLOCK -> {
                into.putInt(values[0]).put((byte) ((count - 1) / 2));
                for (int i = 1; i < count; i++) {
                    into.putInt(values[i]);
                }
            }
            case QUERY_BIOME -> into.putInt(values[0]);
            default -> into.put((byte) values[0]).put((byte) values[1]);
        }
        return into;
    }

    /**
     * Appends a saved-data ANSWER to request {@code request} to the messages in {@code into}, which is in write mode, and returns
     * {@code into}, or a bigger copy when it had no room. It carries the {@link ValueTree} of {@code nbt}, a compound as
     * {@code CompoundTag.write} writes it, or "not found" for null and for NBT whose tree {@link ValueTree} refuses.
     */
    public static ByteBuffer appendSavedData(ByteBuffer into, int request, byte @Nullable [] nbt) {
        int start = into.position();
        if (nbt != null) {
            into = appendAnswer(into, request, QUERY_SAVED_DATA, NO_VALUES, 0);
            ByteBuffer tree = ValueTree.append(into, nbt);
            if (tree != null) {
                // The found byte, after the length, the type, the request and the kind.
                return tree.put(start + 10, (byte) 1).putInt(start, tree.position() - start - Messages.LENGTH_BYTES);
            }
            into.position(start);
        }
        return appendAnswer(into, request, QUERY_SAVED_DATA, NO_VALUES, 0);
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
        float[] rect = floats(payload, 4);
        float[] uv = floats(payload, 4);
        int billboard = Byte.toUnsignedInt(payload.get());
        if (billboard > BILLBOARD_FIXED_Y) {
            throw new ProtocolException("The game's sprite %d has billboard mode %d".formatted(id, billboard));
        }
        return new Sprite(id, texture, axis, rect, uv, billboard);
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

    private static Body decodeBody(ByteBuffer payload) throws ProtocolException {
        need(payload, 13, "BODY");
        int id = id(payload, "body");
        int mask = payload.getInt();
        int flags = Byte.toUnsignedInt(payload.get());
        long count = Integer.toUnsignedLong(payload.getInt());
        need(payload, count * SHAPE_HEADER_BYTES, "BODY");
        BodyShape[] shapes = new BodyShape[(int) count];
        for (int s = 0; s < count; s++) {
            need(payload, SHAPE_HEADER_BYTES, "BODY");
            int type = Byte.toUnsignedInt(payload.get());
            float[] transform = floats(payload, TRANSFORM_FLOATS);
            long values = Integer.toUnsignedLong(payload.getInt());
            need(payload, values * Float.BYTES, "BODY");
            if (!fits(type, values)) {
                throw new ProtocolException("The game's body %d has a shape of type %d with %d values".formatted(id, type, values));
            }
            shapes[s] = new BodyShape(type, transform, floats(payload, (int) values));
        }
        return new Body(id, mask, flags, shapes);
    }

    /** Whether a shape of {@code type} can have {@code values} values. */
    private static boolean fits(int type, long values) {
        return switch (type) {
            case SHAPE_BOX -> values == 3;
            case SHAPE_SPHERE -> values == 1;
            case SHAPE_CAPSULE, SHAPE_CYLINDER -> values == 2;
            case SHAPE_HULL -> values > 0 && values % 3 == 0;
            case SHAPE_TRIANGLES -> values % 9 == 0;
            case SHAPE_PLANE -> values == 4;
            default -> false;
        };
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

    private static ByteBuffer message(ByteBuffer reuse, byte type, int payloadBytes) {
        if (reuse.capacity() < Messages.HEADER_BYTES + payloadBytes) {
            return message(type, payloadBytes);
        }
        return reuse.clear().limit(Messages.HEADER_BYTES + payloadBytes).order(ByteOrder.LITTLE_ENDIAN).putInt(1 + payloadBytes).put(type);
    }
}
