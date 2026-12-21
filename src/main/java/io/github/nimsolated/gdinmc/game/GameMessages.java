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
    public static final int GAME_PROTOCOL_VERSION = 12;

    // Game to mod.
    public static final byte HELLO = 1;
    // 2 to 7 and 12 carried what the mod drew of the game before Godot drew it, and stay reserved.
    public static final byte FREE = 8;
    public static final byte TRANSFORMS = 9;
    public static final byte BLOCK_REGIONS = 10;
    public static final byte BODY = 11;
    public static final byte QUERY = 13;
    /** The first message of a game's second connection, its view link, which carries its pictures. */
    public static final byte VIEW_HELLO = 14;
    /** [P] The game's changes to Minecraft, as {@code writing.Actions} lays out a body of actions. */
    public static final byte ACTIONS = 15;
    /** [P] Whether the game asks for CASTER_CUBES: one byte, 1 while its world holds a visible light with shadows, else 0. */
    public static final byte CASTERS = 16;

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
    /** [P] The results of the game's ACTIONS, as {@code writing.Actions} lays out a body of results. */
    public static final byte ACTION_RESULTS = 110;
    /** [P] Minecraft's cubes round the camera that the game's lights' shadows meet, as the game's MultiMesh takes them. */
    public static final byte CASTER_CUBES = 111;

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
    /** [P] WORLD's flag for a player whose game the server lets make typed writes. */
    public static final int WORLD_WRITES = 1 << 2;
    /** [P] WORLD's flag for a player whose game the server lets run commands. */
    public static final int WORLD_COMMANDS = 1 << 3;
    /** [P] WORLD's flag for a player whose game the server lets use object paths on the server, each step on its list. */
    public static final int WORLD_SERVER_PATHS = 1 << 4;
    /** [P] WORLD's flag for a player whose game may read values on their own client through object paths. */
    public static final int WORLD_CLIENT_PATHS = 1 << 5;
    /** [P] WORLD's flag for a player whose game may also change values on their own client through object paths. */
    public static final int WORLD_CLIENT_PATH_WRITES = 1 << 6;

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
    private static final int WORLD_BYTES = 4 + 1 + 4 + 4 + 4 + 4 + 4 + 4 + 4;
    private static final int PLACEMENT_BYTES = 3 * 4 + 3 * Float.BYTES + 1;

    /**
     * A region is min x, y, z then max x, y, z in whole cells, the max past the last cell, then its key: the game gives the same body or
     * piece of a path the same key from one BLOCK_REGIONS to the next.
     */
    public static final int REGION_INTS = 7;
    /** A cell is x, y, z then its shape id, or -1 for no block. */
    public static final int CELL_INTS = 4;
    /** BLOCK_CELLS's shape id for a cell that holds no block any more. */
    public static final int NO_BLOCK = -1;
    private static final int OWNER_BYTES = 1 + 9 * Float.BYTES;
    /**
     * A cube of CASTER_CUBES is a MultiMesh's 3D transform: each row of its basis followed by that coordinate of the cube's centre in
     * the game's space. At {@code SolidShell.MAX_CUBES} the message is 960,009 bytes, below the 2 MiB that the game's
     * {@code game_connection.gd} takes in one message.
     */
    public static final int CASTER_CUBE_FLOATS = 12;

    /** Bounds what one message can make the mod allocate. A BODY with a large concave shape is the largest. */
    public static final int MAX_MESSAGE_BYTES = 1 << 26;
    /** Ids index plain arrays, so this bounds those arrays. Each kind has its own ids. */
    public static final int MAX_ID = 1 << 20;

    /** FREE's only kind left: a body. Kinds 1 to 3 freed meshes, textures and materials, and stay reserved. */
    public static final int FREE_OBJECT = 4;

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

    /** The game proves with the session token that GDinMC's editor started it. */
    public record Hello(int protocolVersion, String token) {
    }

    /**
     * A view link's start: the session token, the game it belongs to as its WELCOME named it, and the game's window, a native handle
     * as the editor's HELLO gives one, and process.
     */
    public record ViewHello(String token, int game, long window, long process) {
    }

    /** A message the reader queues for the client tick. TRANSFORMS are not: they go straight into a batch. */
    public sealed interface Message permits Free, Body {
    }

    public record Free(int kind, int id) implements Message {
    }

    /** One shape of a body: a {@code SHAPE_} type, its place in the body as a transform, and its values. */
    public record BodyShape(int type, float[] transform, float[] values) {
    }

    /**
     * A collision object's whole shape set, sent again when it changes. Its transform rides in TRANSFORMS. The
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

    /** Reads a CASTERS payload: whether the game asks for CASTER_CUBES. */
    public static boolean decodeCasters(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 1) {
            throw new ProtocolException("The game's CASTERS has %d bytes, not 1".formatted(payload.remaining()));
        }
        byte asking = payload.get();
        if (asking != 0 && asking != 1) {
            throw new ProtocolException("The game's CASTERS says %d, neither 0 nor 1".formatted(asking));
        }
        return asking == 1;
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

    /** Reads the regions after {@link #regionCount} into {@code regions}, {@link #REGION_INTS} ints each, allocating nothing. */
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

    /**
     * A WORLD message, written into {@code reuse} when it is big enough. The dimension is a string index, the volume is
     * Minecraft's master volume and the brightness its light at the camera, both from 0 to 1.
     */
    public static ByteBuffer encodeWorld(ByteBuffer reuse, int tick, int flags, int timeOfDay, int day, float rain, float thunder,
            int dimension, float volume, float brightness) {
        return message(reuse, WORLD, WORLD_BYTES).putInt(tick).put((byte) flags).putInt(timeOfDay).putInt(day).putFloat(rain)
                .putFloat(thunder).putInt(dimension).putFloat(volume).putFloat(brightness).flip();
    }

    /**
     * A PLACEMENT message, which the game gets before any block: the world's block corner x, y, z its cells count from, where that
     * corner sits in the game's space, and the Owner's facing in quarter turns.
     */
    /**
     * A CASTER_CUBES message for the first {@code count} cubes of {@code cubes}, x, y and z each in the world's blocks, placed in the
     * game's space by {@code placement}. Written into {@code reuse} when it is big enough, as BLOCK_CELLS is.
     */
    public static ByteBuffer encodeCasterCubes(ByteBuffer reuse, int[] cubes, int count, Placement placement) {
        ByteBuffer message = message(reuse, CASTER_CUBES, 4 + count * CASTER_CUBE_FLOATS * Float.BYTES).putInt(count);
        double[] cellOrigin = placement.cellOrigin();
        int[] cell = new int[3];
        for (int i = 0; i < count; i++) {
            placement.blockToCell(cubes[i * 3], cubes[i * 3 + 1], cubes[i * 3 + 2], cell, 0);
            // A full cube looks the same at every quarter turn, so the basis is always the identity.
            message.putFloat(1f).putFloat(0f).putFloat(0f).putFloat((float) (cell[0] + cellOrigin[0] + 0.5));
            message.putFloat(0f).putFloat(1f).putFloat(0f).putFloat((float) (cell[1] + cellOrigin[1] + 0.5));
            message.putFloat(0f).putFloat(0f).putFloat(1f).putFloat((float) (cell[2] + cellOrigin[2] + 0.5));
        }
        return message.flip();
    }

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
     * Appends an ACTION_RESULTS message of one result to the messages in {@code into}, which is in write mode, and returns {@code into},
     * or a bigger copy when it had no room. {@code detail} holds the result's {@code detailBytes} bytes from its position, which stays.
     */
    public static ByteBuffer appendActionResult(ByteBuffer into, int request, int code, ByteBuffer detail, int detailBytes) {
        int bytes = Messages.HEADER_BYTES + 2 + 4 + 1 + 4 + detailBytes;
        if (into.remaining() < bytes) {
            into = ByteBuffer.allocate(Math.max(into.capacity() * 2, into.position() + bytes)).put(into.flip());
        }
        into.order(ByteOrder.LITTLE_ENDIAN).putInt(bytes - Messages.LENGTH_BYTES).put(ACTION_RESULTS).putShort((short) 1).putInt(request)
                .put((byte) code).putInt(detailBytes).put(into.position(), detail, detail.position(), detailBytes);
        return into.position(into.position() + detailBytes);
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

    private static Free decodeFree(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 5) {
            throw new ProtocolException("The game's FREE is %d bytes, not 5".formatted(payload.remaining()));
        }
        int kind = Byte.toUnsignedInt(payload.get());
        if (kind != FREE_OBJECT) {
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
