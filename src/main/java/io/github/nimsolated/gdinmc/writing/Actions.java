package io.github.nimsolated.gdinmc.writing;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * A game's changes to Minecraft (ADR 0010) as they travel: from the game in ACTIONS, from the client to the server in
 * {@code game_actions}, and back as results. A body of actions is a u16 count, then per action its u32 request, u8 op, u16 byte
 * count and that many bytes. A body of results is a u16 count, then per result its u32 request, u8 code, u32 byte count and that
 * many bytes: nothing for success, or a UTF-8 detail. The lengths let each side walk a body without knowing every op. Little-endian,
 * as the game link is. Plain Java, so the unit tests run it without the game.
 */
public final class Actions {

    // [P] The ops.
    /** The world's day time on every level: an i64 of days times 24000 plus the time of day. */
    public static final int SET_TIME = 1;
    /** The overworld's weather: a u8 of {@link #CLEAR}, {@link #RAIN} or {@link #THUNDER}, then an i32 of ticks, -1 for the default. */
    public static final int SET_WEATHER = 2;
    /** A block in the sender's level: an i32 each of x, y and z, then the block's text, as {@code /setblock} takes it, in UTF-8. */
    public static final int SET_BLOCK = 3;
    // The entity ops start with the entity's i32 network id, which the server finds in the sender's level.
    /** Then an f64 each of x, y and z in Minecraft's coordinates, as {@code /tp} moves it. */
    public static final int TELEPORT = 10;
    /** Then an f32 of yaw and one of pitch, in degrees. */
    public static final int LOOK = 11;
    /** Then an f64 each of x, y and z, in blocks a tick. */
    public static final int VELOCITY = 12;
    /** Then a u8, 1 for a name and 0 for none, then the name's text in UTF-8. */
    public static final int CUSTOM_NAME = 13;
    /** Then a u8 of {@link #GLOWING} or {@link #INVISIBLE}, then a u8, 1 for on. */
    public static final int FLAG = 14;
    /** Then a u8 of {@link #FIRE}, {@link #FROZEN} or {@link #AIR}, then an i32 of ticks. */
    public static final int TICKS = 15;
    /** Then the i32 network id of the vehicle to ride, or -1 to get off. */
    public static final int VEHICLE = 16;
    /** Then the i32 network id of the entity to hold the lead, or -1 to drop it. */
    public static final int LEASH = 17;
    /** Then SNBT text to merge into the entity's saved data, as {@code /data merge entity} does. Not for players. */
    public static final int MERGE_DATA = 18;
    // The living entity ops, after the entity's id.
    /** Then an f32 of health. 0 kills the entity. */
    public static final int HEALTH = 20;
    /** Then an f32 of absorption. */
    public static final int ABSORPTION = 21;
    /** Then an f32 of damage, dealt as generic damage. */
    public static final int DAMAGE = 22;
    /** Then an f64 of the base value, then the attribute's id as text. */
    public static final int ATTRIBUTE_BASE = 23;
    /** Then an i32 of ticks, -1 for endless, a u8 of the amplifier, one below the level, then the effect's id as text. */
    public static final int ADD_EFFECT = 24;
    /** Then the effect's id as text. */
    public static final int REMOVE_EFFECT = 25;
    /** Then the i32 network id of the mob's target, or -1 for none. */
    public static final int TARGET = 26;
    /** Then a u8 of {@link #MAINHAND} to {@link #BODY}, an i32 count, then the item as {@code /give} takes it. */
    public static final int EQUIPMENT = 27;
    /** Then a u8, 1 for a baby. */
    public static final int BABY = 28;
    /** Then an i32 of arrows stuck. */
    public static final int ARROWS = 29;
    // The player ops, after the player's id.
    /** Then a u8 of the game mode's id, 0 survival to 3 spectator. */
    public static final int GAME_MODE = 30;
    /** Then a u8 of {@link #HUNGER} or {@link #SATURATION}, then an f32. */
    public static final int FOOD = 31;
    /** Then a u8 of {@link #XP_LEVEL} or {@link #XP_PROGRESS}, then an f32. */
    public static final int XP = 32;
    /** Then a u8 of the hotbar slot, 0 to 8. */
    public static final int SELECTED_SLOT = 33;
    /** Then a u8 of the inventory slot, an i32 count, then the item as {@code /give} takes it. */
    public static final int INVENTORY_SLOT = 34;
    /** An item entity's: then an i32 count, then the item as {@code /give} takes it. */
    public static final int ITEM = 35;
    /**
     * A command's text, as a player types it, with or without its slash. Its ok result's detail is {@link #COMMAND_RESULT_BYTES}, a u8
     * of 1 when it succeeded and an i32 of its result, then its output.
     */
    public static final int COMMAND = 40;
    /**
     * An object path's value (see {@link ObjectPaths}): a u8 of {@link #CLIENT_SIDE} or {@link #SERVER_SIDE}, then the path. Its ok
     * result's detail is the value's {@code ValueTree}.
     */
    public static final int PATH_GET = 50;
    /** A field set through an object path: a u8 of the side, then the path, {@code =} and the value. */
    public static final int PATH_SET = 51;

    // [P] The result codes.
    public static final int OK = 0;
    /** The server's or the client's config turns game writes off. */
    public static final int OFF = 1;
    /** The player's permission level is below the one the server asks for. */
    public static final int PERMISSION = 2;
    /** The write targets another player, which the server does not allow. */
    public static final int OTHER_PLAYER = 3;
    /** Past the player's limit. */
    public static final int RATE = 4;
    /** The target is not there: an entity the server does not pair the player with, or a chunk not loaded. */
    public static final int NOT_FOUND = 5;
    /** An op this side does not know, a payload of the wrong size, or a value out of range. */
    public static final int INVALID = 6;
    /** The server has no GDinMC. */
    public static final int NO_SERVER = 7;
    /** The server did not answer in time. */
    public static final int TIMEOUT = 8;

    // [P] The path ops' sides.
    public static final int CLIENT_SIDE = 0;
    public static final int SERVER_SIDE = 1;

    // SET_WEATHER's kinds, as the weather command names them.
    public static final int CLEAR = 0;
    public static final int RAIN = 1;
    public static final int THUNDER = 2;

    // FLAG's flags and TICKS' counts.
    public static final int GLOWING = 0;
    public static final int INVISIBLE = 1;
    public static final int FIRE = 0;
    public static final int FROZEN = 1;
    public static final int AIR = 2;

    // EQUIPMENT's slots, in Minecraft's EquipmentSlot order.
    public static final int MAINHAND = 0;
    public static final int OFFHAND = 1;
    public static final int FEET = 2;
    public static final int LEGS = 3;
    public static final int CHEST = 4;
    public static final int HEAD = 5;
    public static final int BODY = 6;

    // FOOD's and XP's values.
    public static final int HUNGER = 0;
    public static final int SATURATION = 1;
    public static final int XP_LEVEL = 0;
    public static final int XP_PROGRESS = 1;

    /** An action's request, op and byte count. */
    public static final int ACTION_HEADER_BYTES = 4 + 1 + 2;
    /** A result's request, code and byte count. */
    public static final int RESULT_HEADER_BYTES = 4 + 1 + 4;
    /** [P] The most bytes of one body of actions, the count included, under the 32,767 bytes of a payload no side registered. */
    public static final int MAX_BODY_BYTES = 32_000;
    /** [P] A detail is cut to this many UTF-8 bytes. */
    public static final int MAX_DETAIL_BYTES = 4096;
    /** [P] The most UTF-8 bytes of a text in an action, such as a block's or a name. */
    public static final int MAX_TEXT_BYTES = 16_384;
    /** A command result's success and result, before its output. */
    public static final int COMMAND_RESULT_BYTES = 1 + Integer.BYTES;
    /** [P] The deepest SNBT, item or command text may nest its brackets, as Minecraft's parsers recurse on them. */
    public static final int MAX_NESTING = 64;

    private static final int SET_TIME_BYTES = Long.BYTES;
    private static final int SET_WEATHER_BYTES = 1 + Integer.BYTES;

    private Actions() {
    }

    /**
     * Checks that {@code body}, from its position to its limit, is a whole body of actions, and returns its count, leaving the position
     * at the first action. A body that breaks the format ends the link that sent it.
     */
    public static int check(ByteBuffer body) throws ProtocolException {
        body.order(ByteOrder.LITTLE_ENDIAN);
        if (body.remaining() < 2) {
            throw new ProtocolException("A body of actions has no count");
        }
        int start = body.position();
        int count = Short.toUnsignedInt(body.getShort(start));
        int at = start + 2;
        for (int i = 0; i < count; i++) {
            if (body.limit() - at < ACTION_HEADER_BYTES) {
                throw new ProtocolException("Action %d of %d runs past its body".formatted(i, count));
            }
            at += ACTION_HEADER_BYTES + Short.toUnsignedInt(body.getShort(at + 5));
            if (at > body.limit()) {
                throw new ProtocolException("Action %d of %d runs past its body".formatted(i, count));
            }
        }
        if (at != body.limit()) {
            throw new ProtocolException("A body of actions has %d bytes past its %d actions".formatted(body.limit() - at, count));
        }
        body.position(start + 2);
        return count;
    }

    /** The request of the action at {@code at}. */
    public static int request(ByteBuffer body, int at) {
        return body.getInt(at);
    }

    public static int op(ByteBuffer body, int at) {
        return Byte.toUnsignedInt(body.get(at + 4));
    }

    /** The byte count of the payload of the action at {@code at}. */
    public static int payloadBytes(ByteBuffer body, int at) {
        return Short.toUnsignedInt(body.getShort(at + 5));
    }

    /** Where the action after the one at {@code at} starts. */
    public static int next(ByteBuffer body, int at) {
        return at + ACTION_HEADER_BYTES + payloadBytes(body, at);
    }

    /** Whether a payload of {@code bytes} fits {@code op}, which this side knows. */
    public static boolean fits(int op, int bytes) {
        return switch (op) {
            case SET_TIME -> bytes == SET_TIME_BYTES;
            case SET_WEATHER -> bytes == SET_WEATHER_BYTES;
            case SET_BLOCK -> textAfter(bytes, 3 * Integer.BYTES);
            case TELEPORT, VELOCITY -> bytes == Integer.BYTES + 3 * Double.BYTES;
            case LOOK -> bytes == Integer.BYTES + 2 * Float.BYTES;
            case CUSTOM_NAME -> bytes > Integer.BYTES && bytes <= Integer.BYTES + 1 + MAX_TEXT_BYTES;
            case FLAG -> bytes == Integer.BYTES + 2;
            case TICKS -> bytes == Integer.BYTES + 1 + Integer.BYTES;
            case VEHICLE, LEASH, TARGET, ARROWS -> bytes == 2 * Integer.BYTES;
            case MERGE_DATA, REMOVE_EFFECT -> textAfter(bytes, Integer.BYTES);
            case HEALTH, ABSORPTION, DAMAGE -> bytes == Integer.BYTES + Float.BYTES;
            case ATTRIBUTE_BASE -> textAfter(bytes, Integer.BYTES + Double.BYTES);
            case ADD_EFFECT, EQUIPMENT, INVENTORY_SLOT -> textAfter(bytes, Integer.BYTES + 1 + Integer.BYTES);
            case BABY, GAME_MODE, SELECTED_SLOT -> bytes == Integer.BYTES + 1;
            case FOOD, XP -> bytes == Integer.BYTES + 1 + Float.BYTES;
            case ITEM -> textAfter(bytes, 2 * Integer.BYTES);
            case COMMAND -> textAfter(bytes, 0);
            case PATH_GET, PATH_SET -> textAfter(bytes, 1);
            default -> false;
        };
    }

    /** Whether a payload of {@code bytes} holds {@code before} bytes, then a text of at least one byte within the cap. */
    private static boolean textAfter(int bytes, int before) {
        return bytes > before && bytes <= before + MAX_TEXT_BYTES;
    }

    /** Whether {@code op} names an entity first, as every op from {@link #TELEPORT} to {@link #ITEM} does. */
    public static boolean targetsEntity(int op) {
        return op >= TELEPORT && op <= ITEM;
    }

    /**
     * Whether {@code text} opens at most {@code max} brackets, {@code {} or {@code [}, before closing them, counting those in quotes
     * too: a quoted text component is parsed again when the entity loads it.
     */
    public static boolean nestingWithin(String text, int max) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{' || c == '[') {
                if (++depth > max) {
                    return false;
                }
            } else if ((c == '}' || c == ']') && depth > 0) {
                // Never below 0, so closes first cannot pay for opens later in a quoted text parsed again.
                depth--;
            }
        }
        return true;
    }

    /**
     * Appends a result to {@code into}, which is in write mode and starts with the body's count, and returns {@code into}, or a bigger
     * copy when it had no room. The detail is cut to {@link #MAX_DETAIL_BYTES} and to {@code maxDetailBytes}, at a whole character.
     */
    public static ByteBuffer appendResult(ByteBuffer into, int request, int code, String detail, int maxDetailBytes) {
        byte[] text = cut(detail, maxDetailBytes);
        into = room(into, RESULT_HEADER_BYTES + text.length);
        into.putInt(request).put((byte) code).putInt(text.length).put(text);
        return counted(into);
    }

    /**
     * Appends a result to {@code into} as {@link #appendResult} does, whose detail is {@code detail}'s bytes from its position to its
     * limit, uncut, such as an object path's value tree.
     */
    public static ByteBuffer appendResult(ByteBuffer into, int request, int code, ByteBuffer detail) {
        int bytes = detail.remaining();
        into = room(into, RESULT_HEADER_BYTES + bytes);
        into.putInt(request).put((byte) code).putInt(bytes).put(detail);
        return counted(into);
    }

    /**
     * Appends a command's ok result to {@code into} as {@link #appendResult} does: whether it succeeded, its result, then its output, cut
     * to {@link #MAX_DETAIL_BYTES} and to {@code maxDetailBytes} less the two numbers.
     */
    public static ByteBuffer appendCommandResult(ByteBuffer into, int request, boolean success, int result, String output,
            int maxDetailBytes) {
        byte[] text = cut(output, maxDetailBytes - COMMAND_RESULT_BYTES);
        into = room(into, RESULT_HEADER_BYTES + COMMAND_RESULT_BYTES + text.length);
        into.putInt(request).put((byte) OK).putInt(COMMAND_RESULT_BYTES + text.length).put((byte) (success ? 1 : 0)).putInt(result)
                .put(text);
        return counted(into);
    }

    private static byte[] cut(String text, int maxBytes) {
        return text.isEmpty() ? NO_BYTES
                : GameMessages.cut(text.getBytes(StandardCharsets.UTF_8), Math.max(0, Math.min(MAX_DETAIL_BYTES, maxBytes)));
    }

    /** {@code into} with the body's count, at its start, one higher. */
    private static ByteBuffer counted(ByteBuffer into) {
        into.putShort(0, (short) (into.getShort(0) + 1));
        return into;
    }

    /** {@code into} cleared and holding a count of 0, ready for {@link #appendResult}. */
    public static ByteBuffer startResults(ByteBuffer into) {
        return into.clear().order(ByteOrder.LITTLE_ENDIAN).putShort((short) 0);
    }

    private static final byte[] NO_BYTES = {};

    private static ByteBuffer room(ByteBuffer into, int bytes) {
        if (into.remaining() >= bytes) {
            return into;
        }
        ByteBuffer bigger = ByteBuffer.allocate(Math.max(into.capacity() * 2, into.position() + bytes)).order(ByteOrder.LITTLE_ENDIAN);
        return bigger.put(into.flip());
    }
}
