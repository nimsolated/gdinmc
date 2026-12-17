package io.github.nimsolated.gdinmc.game;

import java.nio.ByteBuffer;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * A stack of items as ENTITIES carries it (ADR 0007): its id, count, shown name, damage, max damage, enchantments and attribute
 * modifiers, the item's defaults among them. In ENTITIES, ids, operations and slot groups are string indices. In the server's
 * {@code entity_values} payload they are registry ids and the enums' ordinals, which the client turns into string indices. The name
 * is UTF-8, cut to {@link GameMessages#MAX_NAME_BYTES}. A reader builds one only for a slot whose items changed. Never changed after
 * it is built, so the server thread can hand one to the client thread in singleplayer.
 *
 * @param maxDamage 0 for an item that does not wear
 */
public record ItemValue(int id, int count, byte[] name, int damage, int maxDamage, List<Enchantment> enchantments,
        List<Modifier> modifiers) {

    /** An item counts its enchantments and its modifiers each in a byte. */
    public static final int MAX_ENTRIES = 255;
    /** The most bytes {@link #write} puts for one item: 7417. */
    public static final int MAX_BYTES = 21 + GameMessages.MAX_NAME_BYTES + 8 * MAX_ENTRIES + 20 * MAX_ENTRIES;

    /** An enchantment's id and its level. */
    public record Enchantment(int id, int level) {
    }

    /** An attribute modifier: the attribute it changes, by how much, its operation, and the slot group it works in. */
    public record Modifier(int attribute, double amount, int operation, int slot) {
    }

    public ItemValue {
        name = GameMessages.cut(name, GameMessages.MAX_NAME_BYTES);
        enchantments = enchantments.subList(0, Math.min(enchantments.size(), MAX_ENTRIES));
        modifiers = modifiers.subList(0, Math.min(modifiers.size(), MAX_ENTRIES));
    }

    /** How many bytes {@link #write} puts for {@code item}. */
    public static int bytes(@Nullable ItemValue item) {
        return item == null ? 1 : 21 + item.name.length + 8 * item.enchantments.size() + 20 * item.modifiers.size();
    }

    /** Writes {@code item} into {@code out}, which is little-endian and has room for it: a present byte, then the item when present. */
    public static ByteBuffer write(ByteBuffer out, @Nullable ItemValue item) {
        if (item == null) {
            return out.put((byte) 0);
        }
        out.put((byte) 1).putInt(item.id).putInt(item.count).putShort((short) item.name.length).put(item.name).putInt(item.damage)
                .putInt(item.maxDamage).put((byte) item.enchantments.size());
        for (Enchantment enchantment : item.enchantments) {
            out.putInt(enchantment.id).putInt(enchantment.level);
        }
        out.put((byte) item.modifiers.size());
        for (Modifier modifier : item.modifiers) {
            out.putInt(modifier.attribute).putDouble(modifier.amount).putInt(modifier.operation).putInt(modifier.slot);
        }
        return out;
    }
}
