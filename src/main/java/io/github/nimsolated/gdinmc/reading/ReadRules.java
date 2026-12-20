package io.github.nimsolated.gdinmc.reading;

import static io.github.nimsolated.gdinmc.game.GameMessages.INVENTORY_SLOTS;
import static io.github.nimsolated.gdinmc.reading.EntityValues.ATTRIBUTES;
import static io.github.nimsolated.gdinmc.reading.EntityValues.ATTRIBUTE_BYTES;
import static io.github.nimsolated.gdinmc.reading.EntityValues.EFFECTS;
import static io.github.nimsolated.gdinmc.reading.EntityValues.EFFECT_BYTES;
import static io.github.nimsolated.gdinmc.reading.EntityValues.EFFECT_INTS;
import static io.github.nimsolated.gdinmc.reading.EntityValues.ENTRY_HEADER_BYTES;
import static io.github.nimsolated.gdinmc.reading.EntityValues.INVENTORY;
import static io.github.nimsolated.gdinmc.reading.EntityValues.STATS;
import static io.github.nimsolated.gdinmc.reading.EntityValues.STATS_BYTES;
import static io.github.nimsolated.gdinmc.reading.EntityValues.STATS_INTS;
import static io.github.nimsolated.gdinmc.reading.EntityValues.TARGET;
import static io.github.nimsolated.gdinmc.reading.EntityValues.TARGET_BYTES;

import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.ItemValue;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Who gets which of the values only the server knows (ADR 0007). A player whose game reads Minecraft subscribes, and each tick the
 * server's relay feeds the rules and sends what {@link Out} asks for: the groups of {@link EntityValues} that changed since they were
 * last sent to that player, about the player and about each entity the player tracks, and about nothing else. A group is compared by
 * a hash of its values, so an unchanged value goes once, and an effect's hash holds its end tick, so a running effect goes once.
 * Attributes are read at the first look at an entity and then once every {@link EntityStates#ROTA_TICKS} ticks, each entity on its own
 * turn by its id. Another player's effects, stats and inventory go only with {@code otherPlayers}, while a mob's go always. With
 * {@code serverValues} off nothing goes, and a change of either setting tells each subscriber the state and sends everything again.
 *
 * <p>The tracked sets are the server's own pairings of players with entities, kept from login on for every player who has the
 * channel, so a player who subscribes later has them at once. A subscriber gets at most {@link #MAX_PAYLOADS} payloads a tick, each of
 * at most {@link #MAX_ENTRIES} entries and split by size. The entities left over go first on the next tick, so nothing is lost.
 *
 * <p>A subscriber may also ask for the saved data of itself or of an entity it tracks, another player's only with
 * {@code otherPlayers}. {@link #savedData} decides, within question 8's limit of {@link #SAVED_DATA_BURST} at once and one more every
 * {@link #TICKS_PER_SAVED_DATA} ticks. Server thread only. Plain Java, so the unit tests run it without the game.
 */
public final class ReadRules {

    /** [P] The most entries in one payload. */
    public static final int MAX_ENTRIES = 64;
    /** [P] The most payloads a subscriber gets in one tick. */
    public static final int MAX_PAYLOADS = 4;
    /** [P] A payload takes no second entry past this many bytes. See {@link EntityValues#MAX_PAYLOAD_BYTES} for the largest. */
    public static final int SPLIT_BYTES = 256 << 10;
    /** [P] A player may ask for saved data once every this many ticks, 4 times a second, ... */
    public static final int TICKS_PER_SAVED_DATA = 5;
    /** [P] ... and this many times at once. */
    public static final int SAVED_DATA_BURST = 8;
    /** [P] The most bytes of saved data the server sends, as the entity's tag writes them. Past it, the answer is empty. */
    public static final int MAX_SAVED_DATA_BYTES = 512 << 10;

    // What the relay does with a saved-data request.
    /** Nothing, since the asker did not subscribe or the server sends no values. */
    public static final int IGNORE = 0;
    /** An empty answer: past the asker's limit, about an entity it does not track, or about another player without otherPlayers. */
    public static final int REFUSE = 1;
    /** The entity's saved data, if the server pairs the asker with it and it fits {@link #MAX_SAVED_DATA_BYTES}. */
    public static final int ANSWER = 2;

    // What the reader finds for an entity id: nothing it sends values of, a living entity, a mob, which has a target, or a player.
    public static final int NONE = 0;
    public static final int LIVING = 1;
    public static final int MOB = 2;
    public static final int PLAYER = 3;

    /** Reads the server's entities. Each call after {@link #entity} reads the entity it stepped to. */
    public interface Reader {
        /** Steps to {@code player}, whose level the next calls find entities in, and gives its entity id, or -1 while it is offline. */
        int subscriber(UUID player);

        /** Steps to the entity with {@code id}, and gives its kind, {@link #NONE} when it is not in the subscriber's level. */
        int entity(int id);

        /**
         * Writes the entity's effects into {@code effects}, each its registry id, its amplifier and the game time it ends at, -1 for
         * never, in a row. Returns how many, at most a third of the array's length.
         */
        int effects(int[] effects);

        /** Writes the entity's attributes, each its registry id and its value, and returns how many, at most the arrays' length. */
        int attributes(int[] ids, double[] values);

        /** A mob's target's entity id, or -1. */
        int target();

        /** Writes a player's STATS values at the offsets of {@link EntityValues}. */
        void stats(int[] stats);

        /** Writes a player's 36 stacks, the hotbar's nine first, each the object the next two take, with its count and damage. */
        void inventory(Object[] stacks, int[] counts, int[] damages);

        /** Whether a slot's new stack holds the same items as the one sent before. Asked only for a new object of the same numbers. */
        boolean sameItem(Object sent, Object now);

        /** The value of a stack from {@link #inventory}, its ids registry ids, or null for an empty one. */
        @Nullable ItemValue item(Object stack);
    }

    /** What the relay sends. */
    public interface Out {
        /** Tells a subscriber whether the server sends its values. */
        void state(UUID player, boolean serverValues);

        /** Sends a subscriber the body of an {@code entity_values} payload. */
        void values(UUID player, byte[] body);
    }

    /** What one player was last sent about one entity. */
    private static final class Sent {
        final int id;
        /** Where it sits in its watcher's order. */
        int at;
        boolean fresh = true;
        long effects;
        long attributes;
        long stats;
        int target;
        /** A player's inventory as last sent, made at the first INVENTORY. */
        Object @Nullable [] stacks;
        int[] counts;
        int[] damages;

        Sent(int id) {
            this.id = id;
        }
    }

    /** A player with the channel: the entities they track, and whether their game reads the server's values now. */
    private static final class Watcher {
        final UUID player;
        final Int2ObjectOpenHashMap<Sent> tracked = new Int2ObjectOpenHashMap<>();
        /** The tracked entities in the order a tick goes through them, from {@link #cursor} on. */
        final List<Sent> order = new ArrayList<>();
        int cursor;
        Sent self = new Sent(-1);
        boolean subscribed;
        /** Kept from login to logout, so subscribing again does not fill it. */
        final Bucket savedData = new Bucket(TICKS_PER_SAVED_DATA, SAVED_DATA_BURST);

        Watcher(UUID player) {
            this.player = player;
        }
    }

    private final Map<UUID, Watcher> watchers = new HashMap<>();
    private final List<Watcher> subscribers = new ArrayList<>();
    /** serverValues and otherPlayers of the last tick as bits, or -1 before the first. */
    private int settings = -1;

    // The tick's scratch, reused, so a tick in which nothing changed allocates nothing.
    private final int[] effects = new int[EFFECT_INTS * EntityStates.MAX_EFFECTS];
    private final int[] attributeIds = new int[EntityStates.MAX_ATTRIBUTES];
    private final double[] attributeValues = new double[EntityStates.MAX_ATTRIBUTES];
    private final int[] stats = new int[STATS_INTS];
    private final Object[] stacks = new Object[INVENTORY_SLOTS];
    private final int[] counts = new int[INVENTORY_SLOTS];
    private final int[] damages = new int[INVENTORY_SLOTS];
    private final ItemValue[] items = new ItemValue[INVENTORY_SLOTS];
    private @Nullable ByteBuffer body;
    private int entries;
    private int payloads;

    /** The server paired {@code player} with entity {@code id}, or ended the pairing. */
    public void track(UUID player, int id, boolean tracked) {
        if (tracked) {
            Watcher watcher = watchers.computeIfAbsent(player, Watcher::new);
            if (!watcher.tracked.containsKey(id)) {
                Sent sent = new Sent(id);
                sent.at = watcher.order.size();
                watcher.order.add(sent);
                watcher.tracked.put(id, sent);
            }
            return;
        }
        Watcher watcher = watchers.get(player);
        Sent sent = watcher == null ? null : watcher.tracked.remove(id);
        if (sent != null) {
            Sent last = watcher.order.removeLast();
            if (last != sent) {
                watcher.order.set(sent.at, last);
                last.at = sent.at;
            }
        }
    }

    /** {@code player}'s game starts or stops reading the server's values. A start tells them the state, and sends everything again. */
    public void subscribe(UUID player, boolean on, boolean serverValues, Out out) {
        Watcher watcher = watchers.computeIfAbsent(player, Watcher::new);
        if (on) {
            if (!watcher.subscribed) {
                watcher.subscribed = true;
                subscribers.add(watcher);
            }
            sendAgain(watcher);
            out.state(player, serverValues);
        } else if (watcher.subscribed) {
            watcher.subscribed = false;
            subscribers.remove(watcher);
        }
    }

    /**
     * What to do with {@code player}'s request for the saved data of entity {@code id}, a player when {@code ofPlayer}, at server tick
     * {@code tick}. {@code self} is the asker's own entity id. Every request of a subscriber counts against its limit, also one that
     * is refused, so a flood of requests is refused whatever ids it names. The ids are only compared, never trusted.
     */
    public int savedData(UUID player, int self, int id, boolean ofPlayer, int tick, boolean serverValues, boolean otherPlayers) {
        Watcher watcher = watchers.get(player);
        if (!serverValues || watcher == null || !watcher.subscribed) {
            return IGNORE;
        }
        if (!watcher.savedData.take(tick)) {
            return REFUSE;
        }
        if (id != self && (!watcher.tracked.containsKey(id) || ofPlayer && !otherPlayers)) {
            return REFUSE;
        }
        return ANSWER;
    }

    /** {@code player} respawned, which keeps their entity id, and their client forgot what it had of the player that died. */
    public void respawned(UUID player) {
        Watcher watcher = watchers.get(player);
        if (watcher != null) {
            watcher.self = new Sent(watcher.self.id);
        }
    }

    public void logout(UUID player) {
        Watcher watcher = watchers.remove(player);
        if (watcher != null && watcher.subscribed) {
            subscribers.remove(watcher);
        }
    }

    public void clear() {
        watchers.clear();
        subscribers.clear();
        settings = -1;
    }

    /** One server tick, {@code tick} counting them, with the server config's two settings. */
    public void tick(int tick, boolean serverValues, boolean otherPlayers, Reader reader, Out out) {
        int now = (serverValues ? 1 : 0) | (otherPlayers ? 2 : 0);
        if (settings >= 0 && now != settings) {
            for (Watcher watcher : subscribers) {
                sendAgain(watcher);
                out.state(watcher.player, serverValues);
            }
        }
        settings = now;
        if (!serverValues) {
            return;
        }
        // By index, as a for-each would make an iterator every tick.
        for (int i = 0; i < subscribers.size(); i++) {
            Watcher watcher = subscribers.get(i);
            int self = reader.subscriber(watcher.player);
            if (self < 0) {
                continue;
            }
            if (self != watcher.self.id) {
                watcher.self = new Sent(self);
            }
            if (body == null) {
                body = ByteBuffer.allocate(EntityValues.MAX_PAYLOAD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            }
            payloads = 0;
            begin();
            boolean room = visit(watcher, watcher.self, true, tick, otherPlayers, reader, out);
            int count = watcher.order.size();
            for (int step = 0; room && step < count; step++) {
                int at = (watcher.cursor + step) % count;
                if (!visit(watcher, watcher.order.get(at), false, tick, otherPlayers, reader, out)) {
                    // It goes first next tick, so a busy tick never starves the entities after it.
                    watcher.cursor = at;
                    room = false;
                }
            }
            flush(watcher, out);
        }
    }

    /** Writes what changed of the entity {@code sent} stands for, and tells whether the tick's payloads had room for it. */
    private boolean visit(Watcher watcher, Sent sent, boolean self, int tick, boolean otherPlayers, Reader reader, Out out) {
        int kind = reader.entity(sent.id);
        if (kind == NONE) {
            return true;
        }
        boolean fresh = sent.fresh;
        boolean gated = kind == PLAYER && !self;
        int groups = 0;
        int effectCount = 0;
        long effectsHash = 0;
        if (!gated || otherPlayers) {
            effectCount = reader.effects(effects);
            effectsHash = hash(effects, EFFECT_INTS * effectCount);
            groups |= fresh || effectsHash != sent.effects ? EFFECTS : 0;
        }
        int attributeCount = 0;
        long attributesHash = sent.attributes;
        if (fresh || Math.floorMod(sent.id + tick, EntityStates.ROTA_TICKS) == 0) {
            attributeCount = reader.attributes(attributeIds, attributeValues);
            attributesHash = hash(attributeIds, attributeValues, attributeCount);
            groups |= fresh || attributesHash != sent.attributes ? ATTRIBUTES : 0;
        }
        int target = -1;
        if (kind == MOB) {
            target = reader.target();
            // An entity the player does not track stays unknown to them.
            if (target != watcher.self.id && !watcher.tracked.containsKey(target)) {
                target = -1;
            }
            groups |= fresh || target != sent.target ? TARGET : 0;
        }
        long statsHash = 0;
        long slots = 0;
        if (gated && otherPlayers) {
            reader.stats(stats);
            statsHash = hash(stats, STATS_INTS);
            groups |= fresh || statsHash != sent.stats ? STATS : 0;
            reader.inventory(stacks, counts, damages);
            slots = changedSlots(sent, reader);
            groups |= slots != 0 ? INVENTORY : 0;
        }
        if (groups == 0) {
            return true;
        }
        int bytes = ENTRY_HEADER_BYTES + ((groups & EFFECTS) != 0 ? 2 + EFFECT_BYTES * effectCount : 0)
                + ((groups & ATTRIBUTES) != 0 ? 2 + ATTRIBUTE_BYTES * attributeCount : 0) + ((groups & TARGET) != 0 ? TARGET_BYTES : 0)
                + ((groups & STATS) != 0 ? STATS_BYTES : 0) + ((groups & INVENTORY) != 0 ? 1 : 0);
        for (long left = slots; left != 0; left &= left - 1) {
            int slot = Long.numberOfTrailingZeros(left);
            items[slot] = reader.item(stacks[slot]);
            bytes += 1 + ItemValue.bytes(items[slot]);
        }
        if (!room(watcher, bytes, out)) {
            Arrays.fill(items, null);
            return false;
        }
        write(sent.id, groups, effectCount, attributeCount, target, slots);
        sent.fresh = false;
        sent.effects = effectsHash;
        sent.attributes = attributesHash;
        sent.target = target;
        sent.stats = statsHash;
        if (slots != 0) {
            if (sent.stacks == null) {
                sent.stacks = new Object[INVENTORY_SLOTS];
                sent.counts = new int[INVENTORY_SLOTS];
                sent.damages = new int[INVENTORY_SLOTS];
            }
            for (long left = slots; left != 0; left &= left - 1) {
                int slot = Long.numberOfTrailingZeros(left);
                sent.stacks[slot] = stacks[slot];
                sent.counts[slot] = counts[slot];
                sent.damages[slot] = damages[slot];
            }
        }
        return true;
    }

    /**
     * The slots whose items differ from those sent, by their bit. A new object of the same items, as each slot update makes, is kept
     * as sent at once, so the next tick does not ask again.
     */
    private long changedSlots(Sent sent, Reader reader) {
        if (sent.stacks == null) {
            return (1L << INVENTORY_SLOTS) - 1;
        }
        long changed = 0;
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            Object was = sent.stacks[slot];
            Object now = stacks[slot];
            boolean sameNumbers = counts[slot] == sent.counts[slot] && damages[slot] == sent.damages[slot];
            if (now == was && sameNumbers) {
                continue;
            }
            if (now != was && sameNumbers && reader.sameItem(was, now)) {
                sent.stacks[slot] = now;
            } else {
                changed |= 1L << slot;
            }
        }
        return changed;
    }

    private void write(int id, int groups, int effectCount, int attributeCount, int target, long slots) {
        body.putInt(id).put((byte) groups);
        if ((groups & EFFECTS) != 0) {
            body.putShort((short) effectCount);
            for (int i = 0; i < EFFECT_INTS * effectCount; i += EFFECT_INTS) {
                body.putInt(effects[i]).put((byte) Math.clamp(effects[i + 1], 0, 255)).putInt(effects[i + 2]);
            }
        }
        if ((groups & ATTRIBUTES) != 0) {
            body.putShort((short) attributeCount);
            for (int i = 0; i < attributeCount; i++) {
                body.putInt(attributeIds[i]).putDouble(attributeValues[i]);
            }
        }
        if ((groups & TARGET) != 0) {
            body.putInt(target);
        }
        if ((groups & STATS) != 0) {
            body.putInt(stats[EntityValues.HUNGER]).putInt(stats[EntityValues.SATURATION]).putInt(stats[EntityValues.XP_LEVEL])
                    .putInt(stats[EntityValues.XP_PROGRESS]).put((byte) Math.clamp(stats[EntityValues.SELECTED_SLOT], 0, 255));
        }
        if ((groups & INVENTORY) != 0) {
            body.put((byte) Long.bitCount(slots));
            for (long left = slots; left != 0; left &= left - 1) {
                int slot = Long.numberOfTrailingZeros(left);
                ItemValue.write(body.put((byte) slot), items[slot]);
                items[slot] = null;
            }
        }
        entries++;
    }

    /**
     * Whether the tick's payloads have room for an entry of {@code bytes}: in the open one, or in a new one when the open one is full
     * by count or would pass {@link #SPLIT_BYTES}, unless the tick's payloads are all used.
     */
    private boolean room(Watcher watcher, int bytes, Out out) {
        if (entries == MAX_ENTRIES || entries > 0 && body.position() + bytes > SPLIT_BYTES) {
            if (payloads + 1 == MAX_PAYLOADS) {
                return false;
            }
            flush(watcher, out);
        }
        return true;
    }

    private void begin() {
        body.clear().putShort((short) 0);
        entries = 0;
    }

    private void flush(Watcher watcher, Out out) {
        if (entries == 0) {
            return;
        }
        body.putShort(0, (short) entries);
        out.values(watcher.player, Arrays.copyOf(body.array(), body.position()));
        payloads++;
        begin();
    }

    /** Sends {@code watcher} everything again, as their client has forgotten it. */
    private static void sendAgain(Watcher watcher) {
        watcher.self = new Sent(watcher.self.id);
        for (Sent sent : watcher.order) {
            sent.fresh = true;
            sent.stacks = null;
        }
    }

    /**
     * A rate limit counted in ticks, such as question 8's: a request passes while fewer than {@code burst} are owed, and one is paid
     * back every {@code ticksPerRequest} ticks. For saved data the client keeps one too, so it never sends what the server would refuse
     * for its rate.
     */
    public static final class Bucket {
        private final int ticksPerRequest;
        private final int burst;
        /** The tick by which every request that passed is paid back. */
        private long paidBy = Long.MIN_VALUE;

        public Bucket(int ticksPerRequest, int burst) {
            this.ticksPerRequest = ticksPerRequest;
            this.burst = burst;
        }

        /** Whether a request at {@code tick} passes, which counts it. Ticks never go back. */
        public boolean take(long tick) {
            long from = Math.max(paidBy, tick);
            if (from - tick > (long) (burst - 1) * ticksPerRequest) {
                return false;
            }
            paidBy = from + ticksPerRequest;
            return true;
        }
    }

    private static long hash(int[] values, int count) {
        long hash = count;
        for (int i = 0; i < count; i++) {
            hash = mix(hash, values[i]);
        }
        return hash;
    }

    private static long hash(int[] ids, double[] values, int count) {
        long hash = count;
        for (int i = 0; i < count; i++) {
            hash = mix(mix(hash, ids[i]), Double.doubleToLongBits(values[i]));
        }
        return hash;
    }

    /** Each step is one-to-one in both inputs, so two lists that differ in one value never hash alike. */
    private static long mix(long hash, long value) {
        long mixed = (hash ^ value) * 0x9E3779B97F4A7C15L;
        return mixed ^ mixed >>> 32;
    }
}
