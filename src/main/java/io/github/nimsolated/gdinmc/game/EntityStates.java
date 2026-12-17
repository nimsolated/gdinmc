package io.github.nimsolated.gdinmc.game;

import static io.github.nimsolated.gdinmc.game.GameMessages.ATTRIBUTES;
import static io.github.nimsolated.gdinmc.game.GameMessages.EFFECTS;
import static io.github.nimsolated.gdinmc.game.GameMessages.EQUIPMENT;
import static io.github.nimsolated.gdinmc.game.GameMessages.EQUIPMENT_SLOTS;
import static io.github.nimsolated.gdinmc.game.GameMessages.FLAG_NEAR;
import static io.github.nimsolated.gdinmc.game.GameMessages.GONE;
import static io.github.nimsolated.gdinmc.game.GameMessages.INVENTORY;
import static io.github.nimsolated.gdinmc.game.GameMessages.INVENTORY_SLOTS;
import static io.github.nimsolated.gdinmc.game.GameMessages.KIND_ENTITY;
import static io.github.nimsolated.gdinmc.game.GameMessages.KIND_LIVING;
import static io.github.nimsolated.gdinmc.game.GameMessages.KIND_PLAYER;
import static io.github.nimsolated.gdinmc.game.GameMessages.LINKS;
import static io.github.nimsolated.gdinmc.game.GameMessages.LIVING;
import static io.github.nimsolated.gdinmc.game.GameMessages.MOVE;
import static io.github.nimsolated.gdinmc.game.GameMessages.NAME;
import static io.github.nimsolated.gdinmc.game.GameMessages.PLAYER;
import static io.github.nimsolated.gdinmc.game.GameMessages.SPAWN;
import static io.github.nimsolated.gdinmc.game.GameMessages.STACK;
import static io.github.nimsolated.gdinmc.game.GameMessages.STATE;
import static io.github.nimsolated.gdinmc.game.GameMessages.TARGET;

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
 * no allocation and no bytes. Items are compared by the stack's object, count and damage, and only a slot that differs asks the reader
 * whether its items changed and builds an {@link ItemValue}. An entity no longer read gets GONE, and its row goes to the next new
 * entity. Names and attributes change with no cheap sign, so they are read once every {@link #ROTA_TICKS} scans, each entity on its
 * own turn by its id, and at first sight. A game that starts later has its own rows, so its first scan sends every entity whole.
 * STATE's near flag is on while the entity's hitbox touches a region the game asked blocks for, so the game gives it a body exactly
 * where blocks are solid. A living entity's effects and a mob's target come from the server's values through the reader, and only
 * once the server sent them. Client thread only.
 */
public final class EntityStates {

    /** [P] Scans between two reads of an entity's names and attributes, so a new value reaches the game at most half a second late. */
    public static final int ROTA_TICKS = 10;
    /** LINKS counts the passengers in a byte. */
    public static final int MAX_PASSENGERS = 255;
    /** The most attributes a reader writes for an entity. */
    public static final int MAX_ATTRIBUTES = 1024;
    /** [P] The most effects a reader writes for an entity. Minecraft has fewer than 40, and a large pack a few hundred. */
    public static final int MAX_EFFECTS = 1024;

    // Where the reader writes each stack: EQUIPMENT's slots in their bit order, then INVENTORY's, then a dropped item's STACK.
    public static final int INVENTORY_SLOT = EQUIPMENT_SLOTS;
    public static final int STACK_SLOT = INVENTORY_SLOT + INVENTORY_SLOTS;
    public static final int ITEM_SLOTS = STACK_SLOT + 1;

    // SPAWN's body classes: what the entity's body in the game is while it is near.
    public static final int BODY_NONE = 0;
    public static final int BODY_SOLID = 1;
    public static final int BODY_DETECTED = 2;

    // Where the reader writes each value in its ints, a float as its bits: STATE's, LINKS' but the passengers, LIVING's, PLAYER's
    // but the name, and TARGET's. Only a living entity's LIVING and TARGET values and a player's PLAYER values are read.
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
    public static final int TARGET_ID = 19;
    public static final int VALUES = 20;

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

        /**
         * Writes the stacks the entity holds into {@code stacks} at the slots above, each the object {@link #sameItem} and {@link #item}
         * take, with its count and damage into {@code counts} and {@code damages}: a living entity's equipment, a player's inventory
         * when the client knows it, and a dropped item's stack. Returns which of EQUIPMENT, INVENTORY and STACK it wrote.
         */
        int items(Object[] stacks, int[] counts, int[] damages);

        /** Whether a slot's new stack holds the same items as the one sent before. Asked only for a new object of the same numbers. */
        boolean sameItem(Object sent, Object now);

        /** The value of a stack from {@link #items}, or null for an empty one. */
        @Nullable ItemValue item(Object stack);

        /** Writes a living entity's attributes, ids as string indices, and returns how many, at most {@link #MAX_ATTRIBUTES}. */
        int attributes(int[] ids, double[] values);

        /**
         * Writes a living entity's effects into {@code effects}, each its id as a string index, its amplifier and the game time it
         * ends at, -1 for never, in a row. Returns how many, at most {@link #MAX_EFFECTS}, or -1 while the server has sent none.
         */
        int effects(int[] effects);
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
    /** Per row and item slot, the stack last sent as the reader gave it, and its count and damage then. */
    private Object[] stacks = new Object[16 * ITEM_SLOTS];
    private int[] stackCounts = new int[16 * ITEM_SLOTS];
    private int[] stackDamages = new int[16 * ITEM_SLOTS];
    private int[][] attributeIds = new int[16][];
    private double[][] attributeValues = new double[16][];
    /** Per row, the effects last sent as {@link Reader#effects} writes them, or null before the first. */
    private int[][] effects = new int[16][];
    private int scans;

    // The scan's scratch.
    private final double[] move = new double[MOVE_VALUES];
    private final double[] velocity = new double[3];
    private final int[] moveBits = new int[MOVE_VALUES];
    private final int[] read = new int[VALUES];
    private final int[] riders = new int[MAX_PASSENGERS];
    /** The hitbox in the game's space, min x, y, z then max x, y, z. */
    private final double[] box = new double[6];
    private final Object[] readStacks = new Object[ITEM_SLOTS];
    private final int[] readCounts = new int[ITEM_SLOTS];
    private final int[] readDamages = new int[ITEM_SLOTS];
    private final int[] readAttributeIds = new int[MAX_ATTRIBUTES];
    private final double[] readAttributeValues = new double[MAX_ATTRIBUTES];
    private final int[] readEffects = new int[3 * MAX_EFFECTS];
    /** The entity's item slots that changed, by their bit, and their values while its entry is written. */
    private long changedSlots;
    private final ItemValue[] changedItems = new ItemValue[ITEM_SLOTS];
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
            boolean living = kind == KIND_LIVING || kind == KIND_PLAYER;
            if (fresh || Math.floorMod(id - scans, ROTA_TICKS) == 0) {
                if (namesChanged(reader, row) || fresh) {
                    mask |= NAME;
                }
                if (living && (attributesChanged(reader, row) || fresh)) {
                    mask |= ATTRIBUTES;
                }
            }
            if (living && (changed(values, row * VALUES + HEALTH, read, HEALTH, ARROWS + 1 - HEALTH) || fresh)) {
                mask |= LIVING;
            }
            // Neither goes at SPAWN on its own: a row starts with no effects and no target, which is what the game knows.
            if (living && effectsChanged(reader, row)) {
                mask |= EFFECTS;
            }
            if (living && changed(values, row * VALUES + TARGET_ID, read, TARGET_ID, 1)) {
                mask |= TARGET;
            }
            changedSlots = 0;
            if (kind != KIND_ENTITY) {
                mask |= itemsChanged(reader, row);
            }
            if (kind == KIND_PLAYER && (changed(values, row * VALUES + GAME_MODE, read, GAME_MODE, SELECTED_SLOT + 1 - GAME_MODE)
                    | playerNameChanged(reader, row) || fresh)) {
                mask |= PLAYER;
            }
            if (mask != 0) {
                write(reader, row, mask, uuidMost, uuidLeast, kind, body, type);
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
        // Null and 0 differ from every stack, even an empty one, so the new entity's slots all go out.
        Arrays.fill(stacks, row * ITEM_SLOTS, (row + 1) * ITEM_SLOTS, null);
        Arrays.fill(stackCounts, row * ITEM_SLOTS, (row + 1) * ITEM_SLOTS, 0);
        Arrays.fill(stackDamages, row * ITEM_SLOTS, (row + 1) * ITEM_SLOTS, 0);
        attributeIds[row] = null;
        attributeValues[row] = null;
        effects[row] = null;
        values[row * VALUES + TARGET_ID] = -1;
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
        stacks = Arrays.copyOf(stacks, size * ITEM_SLOTS);
        stackCounts = Arrays.copyOf(stackCounts, size * ITEM_SLOTS);
        stackDamages = Arrays.copyOf(stackDamages, size * ITEM_SLOTS);
        attributeIds = Arrays.copyOf(attributeIds, size);
        attributeValues = Arrays.copyOf(attributeValues, size);
        effects = Arrays.copyOf(effects, size);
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

    /** Reads the attributes, and tells whether one came, went or has another value, keeping them if so. */
    private boolean attributesChanged(Reader reader, int row) {
        int count = reader.attributes(readAttributeIds, readAttributeValues);
        int[] ids = attributeIds[row];
        if (ids != null && Arrays.equals(ids, 0, ids.length, readAttributeIds, 0, count)
                && Arrays.equals(attributeValues[row], 0, ids.length, readAttributeValues, 0, count)) {
            return false;
        }
        attributeIds[row] = Arrays.copyOf(readAttributeIds, count);
        attributeValues[row] = Arrays.copyOf(readAttributeValues, count);
        return true;
    }

    /** Reads the effects, and tells whether the server sent some that differ from those sent, keeping them if so. */
    private boolean effectsChanged(Reader reader, int row) {
        int count = reader.effects(readEffects);
        if (count < 0) {
            return false;
        }
        int[] sent = effects[row];
        if (sent != null && Arrays.equals(sent, 0, sent.length, readEffects, 0, 3 * count)) {
            return false;
        }
        effects[row] = Arrays.copyOf(readEffects, 3 * count);
        return true;
    }

    /** Reads the stacks, and gives which of EQUIPMENT, INVENTORY and STACK have a slot whose items changed, each in changedSlots. */
    private int itemsChanged(Reader reader, int row) {
        int groups = reader.items(readStacks, readCounts, readDamages);
        int changed = 0;
        if ((groups & EQUIPMENT) != 0 && slotsChanged(reader, row, 0, EQUIPMENT_SLOTS)) {
            changed |= EQUIPMENT;
        }
        if ((groups & INVENTORY) != 0 && slotsChanged(reader, row, INVENTORY_SLOT, INVENTORY_SLOTS)) {
            changed |= INVENTORY;
        }
        if ((groups & STACK) != 0 && slotsChanged(reader, row, STACK_SLOT, 1)) {
            changed |= STACK;
        }
        return changed;
    }

    /** Whether a slot of {@code count} from {@code first} holds other items than were sent, keeping each slot's stack in the row. */
    private boolean slotsChanged(Reader reader, int row, int first, int count) {
        boolean changed = false;
        for (int slot = first; slot < first + count; slot++) {
            int at = row * ITEM_SLOTS + slot;
            Object sent = stacks[at];
            Object now = readStacks[slot];
            boolean sameNumbers = readCounts[slot] == stackCounts[at] && readDamages[slot] == stackDamages[at];
            if (now == sent && sameNumbers) {
                continue;
            }
            // The same object with other numbers changed in place. A new object, as each slot update from the server is, may hold
            // the same items.
            if (now == sent || !sameNumbers || sent == null || !reader.sameItem(sent, now)) {
                changedSlots |= 1L << slot;
                changed = true;
            }
            stacks[at] = now;
            stackCounts[at] = readCounts[slot];
            stackDamages[at] = readDamages[slot];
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

    /** Writes the row's entry with the groups in {@code mask}, from what the row now holds and the stacks of changedSlots. */
    private void write(Reader reader, int row, int mask, long uuidMost, long uuidLeast, int kind, int body, int type) {
        int passengerCount = passengers[row] == null ? 0 : passengers[row].length;
        byte[] shown = (mask & NAME) != 0 ? GameMessages.nameBytes(shownTexts[row]) : NO_TEXT;
        byte[] custom = (mask & NAME) != 0 && customTexts[row] != null ? GameMessages.nameBytes(customTexts[row]) : NO_TEXT;
        byte[] playerName = (mask & PLAYER) != 0 ? GameMessages.nameBytes(playerNames[row]) : NO_TEXT;
        int attributeCount = (mask & ATTRIBUTES) != 0 ? attributeIds[row].length : 0;
        int bytes = 8 + ((mask & SPAWN) != 0 ? 22 : 0) + ((mask & MOVE) != 0 ? 4 * MOVE_VALUES : 0) + ((mask & STATE) != 0 ? 18 : 0)
                + ((mask & LINKS) != 0 ? 9 + 4 * passengerCount : 0) + ((mask & NAME) != 0 ? 5 + shown.length + custom.length : 0)
                + ((mask & LIVING) != 0 ? 17 : 0) + ((mask & EQUIPMENT) != 0 ? 1 : 0)
                + ((mask & ATTRIBUTES) != 0 ? 2 + 12 * attributeCount : 0) + ((mask & PLAYER) != 0 ? 24 + playerName.length : 0)
                + ((mask & INVENTORY) != 0 ? 1 : 0) + ((mask & EFFECTS) != 0 ? 2 + 3 * effects[row].length : 0)
                + ((mask & TARGET) != 0 ? 4 : 0);
        for (long slots = changedSlots; slots != 0; slots &= slots - 1) {
            int slot = Long.numberOfTrailingZeros(slots);
            changedItems[slot] = reader.item(stacks[row * ITEM_SLOTS + slot]);
            // An inventory slot comes with its number.
            bytes += ItemValue.bytes(changedItems[slot]) + (slot >= INVENTORY_SLOT && slot < STACK_SLOT ? 1 : 0);
        }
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
        if ((mask & EQUIPMENT) != 0) {
            out.put((byte) (changedSlots & (1 << EQUIPMENT_SLOTS) - 1));
            writeItems(0, EQUIPMENT_SLOTS, false);
        }
        if ((mask & ATTRIBUTES) != 0) {
            out.putShort((short) attributeCount);
            for (int i = 0; i < attributeCount; i++) {
                out.putInt(attributeIds[row][i]).putDouble(attributeValues[row][i]);
            }
        }
        if ((mask & PLAYER) != 0) {
            putText(playerName).putInt(values[at + GAME_MODE]).put((byte) values[at + KNOWN]).putInt(values[at + HUNGER])
                    .putInt(values[at + SATURATION]).putInt(values[at + XP_LEVEL]).putInt(values[at + XP_PROGRESS])
                    .put((byte) values[at + SELECTED_SLOT]);
        }
        if ((mask & INVENTORY) != 0) {
            out.put((byte) Long.bitCount(changedSlots >>> INVENTORY_SLOT & (1L << INVENTORY_SLOTS) - 1));
            writeItems(INVENTORY_SLOT, INVENTORY_SLOTS, true);
        }
        if ((mask & STACK) != 0) {
            writeItems(STACK_SLOT, 1, false);
        }
        if ((mask & EFFECTS) != 0) {
            int[] sent = effects[row];
            out.putShort((short) (sent.length / 3));
            for (int i = 0; i < sent.length; i += 3) {
                out.putInt(sent[i]).put((byte) sent[i + 1]).putInt(sent[i + 2]);
            }
        }
        if ((mask & TARGET) != 0) {
            out.putInt(values[at + TARGET_ID]);
        }
        entryWritten();
    }

    /** Writes the changed items among {@code count} slots from {@code first}, each after its number in the group if {@code numbered}. */
    private void writeItems(int first, int count, boolean numbered) {
        for (int slot = first; slot < first + count; slot++) {
            if ((changedSlots & 1L << slot) != 0) {
                if (numbered) {
                    out.put((byte) (slot - first));
                }
                ItemValue.write(out, changedItems[slot]);
                changedItems[slot] = null;
            }
        }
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
