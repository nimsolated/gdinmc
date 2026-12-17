package io.github.nimsolated.gdinmc.game;

import static io.github.nimsolated.gdinmc.game.GameMessages.FLAG_NEAR;
import static io.github.nimsolated.gdinmc.game.GameMessages.GONE;
import static io.github.nimsolated.gdinmc.game.GameMessages.KIND_LIVING;
import static io.github.nimsolated.gdinmc.game.GameMessages.KIND_PLAYER;
import static io.github.nimsolated.gdinmc.game.GameMessages.LINKS;
import static io.github.nimsolated.gdinmc.game.GameMessages.LIVING;
import static io.github.nimsolated.gdinmc.game.GameMessages.MOVE;
import static io.github.nimsolated.gdinmc.game.GameMessages.NAME;
import static io.github.nimsolated.gdinmc.game.GameMessages.PLAYER;
import static io.github.nimsolated.gdinmc.game.GameMessages.SPAWN;
import static io.github.nimsolated.gdinmc.game.GameMessages.STATE;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;
import org.jetbrains.annotations.Nullable;

/**
 * What one game was last sent about each Minecraft Entity the Owner's client tracks (ADR 0007): one row per entity, in parallel
 * arrays that grow and never shrink. Each {@link #scan} reads every entity through a {@link Reader}, compares each group of ENTITIES
 * with its row on the f32 and ints the game would get, and writes only the groups that differ, so an entity that did not change costs
 * no allocation and no bytes. An entity no longer read gets GONE, and its row goes to the next new entity. Names change with no cheap
 * sign, so they are read once every {@link #ROTA_TICKS} scans, each entity on its own turn by its id, and at first sight. A game that
 * starts later has its own rows, so its first scan sends every entity whole. STATE's near flag is on while the entity's hitbox touches
 * a region the game asked blocks for, so the game gives it a body exactly where blocks are solid. Client thread only.
 */
public final class EntityStates {

    /** [P] Scans between two reads of an entity's names, so a new name reaches the game at most half a second late. */
    public static final int ROTA_TICKS = 10;
    /** LINKS counts the passengers in a byte. */
    public static final int MAX_PASSENGERS = 255;

    // SPAWN's body classes: what the entity's body in the game is while it is near.
    public static final int BODY_NONE = 0;
    public static final int BODY_SOLID = 1;
    public static final int BODY_DETECTED = 2;

    // Where the reader writes each value in its ints, a float as its bits: STATE's, LINKS' but the passengers, LIVING's and PLAYER's
    // but the name. Only a living entity's LIVING values and a player's PLAYER values are read.
    public static final int FLAGS = 0;
    public static final int POSE = 1;
    public static final int WIDTH = 2;
    public static final int HEIGHT = 3;
    public static final int AIR = 4;
    public static final int VEHICLE = 5;
    public static final int LEASH_HOLDER = 6;
    public static final int HEALTH = 7;
    public static final int MAX_HEALTH = 8;
    public static final int ABSORPTION = 9;
    public static final int ARMOR = 10;
    public static final int ARROWS = 11;
    public static final int GAME_MODE = 12;
    public static final int KNOWN = 13;
    public static final int HUNGER = 14;
    public static final int SATURATION = 15;
    public static final int XP_LEVEL = 16;
    public static final int XP_PROGRESS = 17;
    public static final int SELECTED_SLOT = 18;
    public static final int VALUES = 19;

    /** MOVE's values: position x, y, z and velocity per second x, y, z in the game's space, then yaw, pitch and head yaw. */
    private static final int MOVE_VALUES = 9;
    private static final int TICKS_PER_SECOND = 20;
    private static final byte[] NO_TEXT = new byte[0];

    /** Reads the client's entities, one after another, in the world's space. Each call reads the entity {@link #next} stepped to. */
    public interface Reader {
        /** Steps to the next entity, and tells whether there is one. */
        boolean next();

        /** The entity's network id. */
        int id();

        /** The entity's uuid, its most significant bits, then its least. Read once per entity. */
        long uuidMost();

        long uuidLeast();

        /** The entity's {@code GameMessages.KIND_}. Read once per entity. */
        int kind();

        /** The entity's type id as a string index. Read once per entity. */
        int type();

        /** The entity's {@code BODY_} class. Read once per entity. */
        int body();

        /**
         * Writes the entity's x, y, z, its movement this tick x, y, z, its yaw, pitch and head yaw into {@code move}, its values into
         * {@code values} at the offsets above, and its passengers' ids into {@code passengers}, at most {@link #MAX_PASSENGERS}.
         * Returns the passenger count.
         */
        int read(double[] move, int[] values, int[] passengers);

        /** What the entity's shown name is made from, the same object while it holds the same text, so a still name builds none. */
        Object name();

        /** What the entity's custom name is made from, as for {@link #name}, or null when it has none. */
        @Nullable Object customName();

        /** The text of a name from {@link #name} or {@link #customName}. */
        String text(Object name);

        /** A player's name. */
        String playerName();
    }

    private final Placement placement;
    /** Each tracked entity's row by its network id, or -1. */
    private final Int2IntOpenHashMap rowOf = new Int2IntOpenHashMap();
    private int rowCount;
    private int[] free = new int[16];
    private int freeCount;
    private int[] ids = new int[16];
    private int[] kinds = new int[16];
    /** The scan that last read the row's entity; 0 for a free row. */
    private int[] seen = new int[16];
    /** Per row, what the game was last sent: MOVE as float bits, then the other values as {@link Reader#read} writes them. */
    private int[] moves = new int[16 * MOVE_VALUES];
    private int[] values = new int[16 * VALUES];
    private int[][] passengers = new int[16][];
    private Object[] names = new Object[16];
    private Object[] customNames = new Object[16];
    private String[] shownTexts = new String[16];
    private String[] customTexts = new String[16];
    private String[] playerNames = new String[16];
    private int scans;

    // The scan's scratch.
    private final double[] move = new double[MOVE_VALUES];
    private final double[] velocity = new double[3];
    private final int[] moveBits = new int[MOVE_VALUES];
    private final int[] read = new int[VALUES];
    private final int[] riders = new int[MAX_PASSENGERS];
    /** The hitbox in the game's space, min x, y, z then max x, y, z. */
    private final double[] box = new double[6];
    private ByteBuffer out;
    private int messageStart;
    private int entries;

    public EntityStates(Placement placement) {
        this.placement = placement;
        rowOf.defaultReturnValue(-1);
    }

    /**
     * Reads every entity through {@code reader} and appends ENTITIES messages of what changed since the last scan to {@code into},
     * which is in write mode, each message ending past {@link GameMessages#ENTITIES_SPLIT_BYTES}. An entity is near when its hitbox
     * touches one of the {@code cells}' regions. Returns {@code into}, or a bigger copy when it had no room; nothing is appended when
     * nothing changed.
     */
    public ByteBuffer scan(Reader reader, BlockCells cells, ByteBuffer into) {
        scans++;
        out = into.order(ByteOrder.LITTLE_ENDIAN);
        begin();
        while (reader.next()) {
            int id = reader.id();
            int row = rowOf.get(id);
            boolean fresh = row < 0;
            long uuidMost = 0;
            long uuidLeast = 0;
            int type = 0;
            int body = BODY_NONE;
            if (fresh) {
                row = newRow(id, reader.kind());
                uuidMost = reader.uuidMost();
                uuidLeast = reader.uuidLeast();
                type = reader.type();
                body = reader.body();
            }
            seen[row] = scans;
            int count = reader.read(move, read, riders);
            toGame();
            if (near(cells)) {
                read[FLAGS] |= FLAG_NEAR;
            }
            int kind = kinds[row];
            int mask = fresh ? SPAWN : 0;
            // Each comparison copies what differs into the row, so it runs before fresh is asked.
            if (changed(moves, row * MOVE_VALUES, moveBits, 0, MOVE_VALUES) || fresh) {
                mask |= MOVE;
            }
            if (changed(values, row * VALUES + FLAGS, read, FLAGS, AIR + 1 - FLAGS) || fresh) {
                mask |= STATE;
            }
            if (changed(values, row * VALUES + VEHICLE, read, VEHICLE, 2) | passengersChanged(row, count) || fresh) {
                mask |= LINKS;
            }
            if (fresh || Math.floorMod(id - scans, ROTA_TICKS) == 0) {
                if (namesChanged(reader, row) || fresh) {
                    mask |= NAME;
                }
            }
            if ((kind == KIND_LIVING || kind == KIND_PLAYER)
                    && (changed(values, row * VALUES + HEALTH, read, HEALTH, ARROWS + 1 - HEALTH) || fresh)) {
                mask |= LIVING;
            }
            if (kind == KIND_PLAYER && (changed(values, row * VALUES + GAME_MODE, read, GAME_MODE, VALUES - GAME_MODE)
                    | playerNameChanged(reader, row) || fresh)) {
                mask |= PLAYER;
            }
            if (mask != 0) {
                write(row, mask, uuidMost, uuidLeast, kind, body, type);
            }
        }
        for (int row = 0; row < rowCount; row++) {
            if (seen[row] != 0 && seen[row] != scans) {
                writeGone(row);
            }
        }
        end();
        ByteBuffer written = out;
        out = null;
        return written;
    }

    /** How many rows have ever held an entity, free ones included. */
    int rows() {
        return rowCount;
    }

    private int newRow(int id, int kind) {
        int row = freeCount > 0 ? free[--freeCount] : rowCount++;
        if (row == ids.length) {
            grow();
        }
        rowOf.put(id, row);
        ids[row] = id;
        kinds[row] = kind;
        passengers[row] = null;
        names[row] = null;
        customNames[row] = null;
        shownTexts[row] = null;
        customTexts[row] = null;
        playerNames[row] = null;
        return row;
    }

    private void grow() {
        int size = ids.length * 2;
        free = Arrays.copyOf(free, size);
        ids = Arrays.copyOf(ids, size);
        kinds = Arrays.copyOf(kinds, size);
        seen = Arrays.copyOf(seen, size);
        moves = Arrays.copyOf(moves, size * MOVE_VALUES);
        values = Arrays.copyOf(values, size * VALUES);
        passengers = Arrays.copyOf(passengers, size);
        names = Arrays.copyOf(names, size);
        customNames = Arrays.copyOf(customNames, size);
        shownTexts = Arrays.copyOf(shownTexts, size);
        customTexts = Arrays.copyOf(customTexts, size);
        playerNames = Arrays.copyOf(playerNames, size);
    }

    /** Turns what the reader wrote into MOVE's floats in the game's space. */
    private void toGame() {
        placement.toGame(move);
        velocity[0] = move[3];
        velocity[1] = move[4];
        velocity[2] = move[5];
        placement.turnToGame(velocity);
        for (int i = 0; i < 3; i++) {
            moveBits[i] = Float.floatToRawIntBits((float) move[i]);
            moveBits[3 + i] = Float.floatToRawIntBits((float) (velocity[i] * TICKS_PER_SECOND));
            moveBits[6 + i] = Float.floatToRawIntBits((float) move[6 + i]);
        }
    }

    /**
     * Whether the hitbox the reader wrote touches a region of {@code cells}. A quarter turn keeps it upright and square, so it is the
     * same box in the game's space. One of no size has no body, so it is never near.
     */
    private boolean near(BlockCells cells) {
        float width = Float.intBitsToFloat(read[WIDTH]);
        float height = Float.intBitsToFloat(read[HEIGHT]);
        if (!(width > 0 && height > 0)) {
            return false;
        }
        box[0] = move[0] - width / 2;
        box[1] = move[1];
        box[2] = move[2] - width / 2;
        box[3] = move[0] + width / 2;
        box[4] = move[1] + height;
        box[5] = move[2] + width / 2;
        return cells.touches(box);
    }

    /** Whether {@code count} values of {@code now} from {@code from} differ from {@code row}'s from {@code at}, copying them if so. */
    private static boolean changed(int[] row, int at, int[] now, int from, int count) {
        for (int i = 0; i < count; i++) {
            if (row[at + i] != now[from + i]) {
                System.arraycopy(now, from + i, row, at + i, count - i);
                return true;
            }
        }
        return false;
    }

    private boolean passengersChanged(int row, int count) {
        int[] last = passengers[row];
        if (last == null ? count == 0 : Arrays.equals(last, 0, last.length, riders, 0, count)) {
            return false;
        }
        passengers[row] = count == 0 ? null : Arrays.copyOf(riders, count);
        return true;
    }

    /** Reads the names, building a text only for a name made from a new object, and tells whether a text changed. */
    private boolean namesChanged(Reader reader, int row) {
        boolean changed = false;
        Object shown = reader.name();
        if (shown != names[row]) {
            names[row] = shown;
            String text = reader.text(shown);
            if (!text.equals(shownTexts[row])) {
                shownTexts[row] = text;
                changed = true;
            }
        }
        Object custom = reader.customName();
        if (custom != customNames[row]) {
            customNames[row] = custom;
            String text = custom == null ? null : reader.text(custom);
            if (!Objects.equals(text, customTexts[row])) {
                customTexts[row] = text;
                changed = true;
            }
        }
        return changed;
    }

    private boolean playerNameChanged(Reader reader, int row) {
        String name = reader.playerName();
        if (name.equals(playerNames[row])) {
            return false;
        }
        playerNames[row] = name;
        return true;
    }

    /** Writes the row's entry with the groups in {@code mask}, from what the row now holds. */
    private void write(int row, int mask, long uuidMost, long uuidLeast, int kind, int body, int type) {
        int passengerCount = passengers[row] == null ? 0 : passengers[row].length;
        byte[] shown = (mask & NAME) != 0 ? GameMessages.textBytes(shownTexts[row]) : NO_TEXT;
        byte[] custom = (mask & NAME) != 0 && customTexts[row] != null ? GameMessages.textBytes(customTexts[row]) : NO_TEXT;
        byte[] playerName = (mask & PLAYER) != 0 ? GameMessages.textBytes(playerNames[row]) : NO_TEXT;
        int bytes = 8 + ((mask & SPAWN) != 0 ? 22 : 0) + ((mask & MOVE) != 0 ? 4 * MOVE_VALUES : 0) + ((mask & STATE) != 0 ? 18 : 0)
                + ((mask & LINKS) != 0 ? 9 + 4 * passengerCount : 0) + ((mask & NAME) != 0 ? 5 + shown.length + custom.length : 0)
                + ((mask & LIVING) != 0 ? 17 : 0) + ((mask & PLAYER) != 0 ? 24 + playerName.length : 0);
        ensure(bytes);
        out.putInt(ids[row]).putInt(mask);
        int at = row * VALUES;
        if ((mask & SPAWN) != 0) {
            // Big-endian, so the bytes read as the uuid's text does.
            out.putLong(Long.reverseBytes(uuidMost)).putLong(Long.reverseBytes(uuidLeast)).put((byte) kind).put((byte) body).putInt(type);
        }
        if ((mask & MOVE) != 0) {
            for (int i = 0; i < MOVE_VALUES; i++) {
                out.putInt(moves[row * MOVE_VALUES + i]);
            }
        }
        if ((mask & STATE) != 0) {
            out.putShort((short) values[at + FLAGS]).putInt(values[at + POSE]).putInt(values[at + WIDTH]).putInt(values[at + HEIGHT])
                    .putInt(values[at + AIR]);
        }
        if ((mask & LINKS) != 0) {
            out.putInt(values[at + VEHICLE]).putInt(values[at + LEASH_HOLDER]).put((byte) passengerCount);
            for (int i = 0; i < passengerCount; i++) {
                out.putInt(passengers[row][i]);
            }
        }
        if ((mask & NAME) != 0) {
            putText(shown).put((byte) (customTexts[row] != null ? 1 : 0));
            putText(custom);
        }
        if ((mask & LIVING) != 0) {
            out.putInt(values[at + HEALTH]).putInt(values[at + MAX_HEALTH]).putInt(values[at + ABSORPTION]).putInt(values[at + ARMOR])
                    .put((byte) Math.min(values[at + ARROWS], 255));
        }
        if ((mask & PLAYER) != 0) {
            putText(playerName).putInt(values[at + GAME_MODE]).put((byte) values[at + KNOWN]).putInt(values[at + HUNGER])
                    .putInt(values[at + SATURATION]).putInt(values[at + XP_LEVEL]).putInt(values[at + XP_PROGRESS])
                    .put((byte) values[at + SELECTED_SLOT]);
        }
        entryWritten();
    }

    private void writeGone(int row) {
        ensure(8);
        out.putInt(ids[row]).putInt(GONE);
        rowOf.remove(ids[row]);
        seen[row] = 0;
        free[freeCount++] = row;
        entryWritten();
    }

    private ByteBuffer putText(byte[] utf8) {
        return out.putShort((short) utf8.length).put(utf8);
    }

    private void begin() {
        ensure(9);
        messageStart = out.position();
        out.putInt(0).put(GameMessages.ENTITIES).putInt(0);
        entries = 0;
    }

    private void entryWritten() {
        entries++;
        if (out.position() - messageStart > GameMessages.ENTITIES_SPLIT_BYTES) {
            end();
            begin();
        }
    }

    /** Fills in the open message's length and count, or takes it back when it has no entry. */
    private void end() {
        if (entries == 0) {
            out.position(messageStart);
            return;
        }
        out.putInt(messageStart, out.position() - messageStart - 4).putInt(messageStart + 5, entries);
    }

    private void ensure(int bytes) {
        if (out.remaining() < bytes) {
            out = ByteBuffer.allocate(Math.max(out.capacity() * 2, out.position() + bytes)).order(ByteOrder.LITTLE_ENDIAN).put(out.flip());
        }
    }
}
