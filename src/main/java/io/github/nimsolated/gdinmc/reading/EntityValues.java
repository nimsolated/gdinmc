package io.github.nimsolated.gdinmc.reading;

import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ItemValue;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * The body of an {@code entity_values} payload, the values of entities that only the server knows (ADR 0007). Little-endian:
 * {@code [u16 count]}, then per entry {@code [i32 entity id][u8 groups]} and each group in bit order:
 * <ul>
 * <li>EFFECTS {@code [u16 n]}, then n of {@code [i32 effect][u8 amplifier][i32 end tick]}, the whole set. The end tick is the
 * level's game time when the effect ends, or -1 for an endless one, so a running effect is sent once.
 * <li>ATTRIBUTES {@code [u16 n]}, then n of {@code [i32 attribute][f64 value]}, the whole set.
 * <li>TARGET {@code [i32 entity id]}, -1 for none.
 * <li>STATS {@code [i32 hunger][f32 saturation][i32 XP level][f32 XP progress][u8 selected slot]}.
 * <li>INVENTORY {@code [u8 n]}, then n of {@code [u8 slot]} and an item as {@link ItemValue#write} writes it.
 * </ul>
 * Effects, attributes, items and enchantments are the server's registry network ids, which the client's registries share, as
 * Minecraft's own payloads rely on. Plain Java, so the unit tests read and write it without the game.
 */
public final class EntityValues {

    // The groups, by their bit in an entry's groups byte.
    public static final int EFFECTS = 1;
    public static final int ATTRIBUTES = 1 << 1;
    public static final int TARGET = 1 << 2;
    public static final int STATS = 1 << 3;
    public static final int INVENTORY = 1 << 4;
    private static final int ALL_GROUPS = EFFECTS | ATTRIBUTES | TARGET | STATS | INVENTORY;

    /** An effect is its id, amplifier and end tick in a row of ints. */
    public static final int EFFECT_INTS = 3;
    // Where STATS' values sit in their ints, a float as its bits.
    public static final int HUNGER = 0;
    public static final int SATURATION = 1;
    public static final int XP_LEVEL = 2;
    public static final int XP_PROGRESS = 3;
    public static final int SELECTED_SLOT = 4;
    public static final int STATS_INTS = 5;

    static final int ENTRY_HEADER_BYTES = 4 + 1;
    static final int EFFECT_BYTES = 4 + 1 + 4;
    static final int ATTRIBUTE_BYTES = 4 + 8;
    static final int TARGET_BYTES = 4;
    static final int STATS_BYTES = 4 + 4 + 4 + 4 + 1;
    /**
     * An entry with every group full: the header 5, EFFECTS 2 + 9 x 1024, ATTRIBUTES 2 + 12 x 1024, TARGET 4, STATS 17 and INVENTORY
     * 1 + 36 x (1 + 7417), 288,583 bytes. Only a mob has a target and only a player stats and an inventory, so no entry reaches it.
     */
    public static final int MAX_ENTRY_BYTES = ENTRY_HEADER_BYTES + 2 + EFFECT_BYTES * EntityStates.MAX_EFFECTS + 2
            + ATTRIBUTE_BYTES * EntityStates.MAX_ATTRIBUTES + TARGET_BYTES + STATS_BYTES
            + 1 + GameMessages.INVENTORY_SLOTS * (1 + ItemValue.MAX_BYTES);
    /**
     * The largest body. {@link ReadRules} starts a new payload rather than pass {@link ReadRules#SPLIT_BYTES} with a second entry, so
     * a body is its count and one entry at most, 288,585 bytes, or else within the split. Far below the 1,048,576 bytes a clientbound
     * custom payload may have, and the payload's codec refuses a longer one.
     */
    public static final int MAX_PAYLOAD_BYTES = 2 + Math.max(ReadRules.SPLIT_BYTES, MAX_ENTRY_BYTES);

    /** What the server last sent about one entity. A group stays null, or the target -1, until the server sent it. */
    public static final class Values {
        /** Each effect's id, amplifier and end tick in a row. */
        public int @Nullable [] effects;
        public int @Nullable [] attributeIds;
        public double @Nullable [] attributeValues;
        public int target = -1;
        /** Hunger, saturation's bits, XP level, XP progress's bits and the selected slot, at the offsets above. */
        public int @Nullable [] stats;
        /** The 36 slots, the hotbar's nine first, each null when empty. */
        public ItemValue @Nullable [] inventory;
    }

    private EntityValues() {
    }

    /**
     * Reads {@code body} into the values in {@code into} by entity id, adding an entity's when it has none. Every count and length is
     * checked against its cap and against what is left, so a bad body throws {@link IllegalArgumentException} and allocates no more
     * than it holds. The entries before the bad one stay read.
     */
    public static void read(byte[] body, Int2ObjectMap<Values> into) {
        ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        try {
            int count = Short.toUnsignedInt(in.getShort());
            if (count > ReadRules.MAX_ENTRIES) {
                throw new IllegalArgumentException("A payload of " + count + " entries");
            }
            for (int i = 0; i < count; i++) {
                int id = in.getInt();
                int groups = Byte.toUnsignedInt(in.get());
                if ((groups & ~ALL_GROUPS) != 0) {
                    throw new IllegalArgumentException("Unknown groups " + groups);
                }
                Values values = into.computeIfAbsent(id, key -> new Values());
                if ((groups & EFFECTS) != 0) {
                    int[] effects = new int[EFFECT_INTS * count(in, EntityStates.MAX_EFFECTS, EFFECT_BYTES)];
                    for (int at = 0; at < effects.length; at += EFFECT_INTS) {
                        effects[at] = in.getInt();
                        effects[at + 1] = Byte.toUnsignedInt(in.get());
                        effects[at + 2] = in.getInt();
                    }
                    values.effects = effects;
                }
                if ((groups & ATTRIBUTES) != 0) {
                    int attributes = count(in, EntityStates.MAX_ATTRIBUTES, ATTRIBUTE_BYTES);
                    int[] ids = new int[attributes];
                    double[] amounts = new double[attributes];
                    for (int at = 0; at < attributes; at++) {
                        ids[at] = in.getInt();
                        amounts[at] = in.getDouble();
                    }
                    values.attributeIds = ids;
                    values.attributeValues = amounts;
                }
                if ((groups & TARGET) != 0) {
                    values.target = in.getInt();
                }
                if ((groups & STATS) != 0) {
                    values.stats = new int[] {in.getInt(), in.getInt(), in.getInt(), in.getInt(), Byte.toUnsignedInt(in.get())};
                }
                if ((groups & INVENTORY) != 0) {
                    ItemValue[] inventory = values.inventory == null ? new ItemValue[GameMessages.INVENTORY_SLOTS] : values.inventory;
                    int slots = Byte.toUnsignedInt(in.get());
                    for (int at = 0; at < slots; at++) {
                        int slot = Byte.toUnsignedInt(in.get());
                        if (slot >= GameMessages.INVENTORY_SLOTS) {
                            throw new IllegalArgumentException("Inventory slot " + slot);
                        }
                        inventory[slot] = readItem(in);
                    }
                    values.inventory = inventory;
                }
            }
            if (in.hasRemaining()) {
                throw new IllegalArgumentException(in.remaining() + " bytes after the last entry");
            }
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException("A payload that ends inside an entry", e);
        }
    }

    /** A u16 count, checked against {@code max} and against the bytes left for that many of {@code bytes} each. */
    private static int count(ByteBuffer in, int max, int bytes) {
        int count = Short.toUnsignedInt(in.getShort());
        if (count > max || (long) count * bytes > in.remaining()) {
            throw new IllegalArgumentException("A count of " + count);
        }
        return count;
    }

    /** An item as {@link ItemValue#write} writes it, or null for an empty slot. */
    private static @Nullable ItemValue readItem(ByteBuffer in) {
        if (in.get() == 0) {
            return null;
        }
        int id = in.getInt();
        int count = in.getInt();
        int nameBytes = Short.toUnsignedInt(in.getShort());
        if (nameBytes > GameMessages.MAX_NAME_BYTES) {
            throw new IllegalArgumentException("A name of " + nameBytes + " bytes");
        }
        byte[] name = new byte[nameBytes];
        in.get(name);
        int damage = in.getInt();
        int maxDamage = in.getInt();
        int enchantmentCount = Byte.toUnsignedInt(in.get());
        List<ItemValue.Enchantment> enchantments = new ArrayList<>(enchantmentCount);
        for (int i = 0; i < enchantmentCount; i++) {
            enchantments.add(new ItemValue.Enchantment(in.getInt(), in.getInt()));
        }
        int modifierCount = Byte.toUnsignedInt(in.get());
        List<ItemValue.Modifier> modifiers = new ArrayList<>(modifierCount);
        for (int i = 0; i < modifierCount; i++) {
            modifiers.add(new ItemValue.Modifier(in.getInt(), in.getDouble(), in.getInt(), in.getInt()));
        }
        return new ItemValue(id, count, name, damage, maxDamage, enchantments, modifiers);
    }
}
