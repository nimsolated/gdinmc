package io.github.nimsolated.gdinmc.reading;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ItemValue;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** ReadRules against a fake server: who hears which values, how payloads split, and that each payload fits its limit. */
class ReadRulesTest {

    /** The most bytes a clientbound custom payload may have. */
    private static final int CLIENTBOUND_LIMIT = 1_048_576;
    /** The most bytes ByteBufCodecs.byteArray puts before an array of that size: its length as a VarInt. */
    private static final int LENGTH_PREFIX_BYTES = 3;
    private static final UUID ALEX = new UUID(0, 1);
    private static final UUID STEVE = new UUID(0, 2);

    private final ReadRules rules = new ReadRules();
    private final FakeServer server = new FakeServer();
    private final FakeOut out = new FakeOut();
    /** What each player's client has, read from every payload they got. */
    private final Map<UUID, Int2ObjectMap<EntityValues.Values>> clients = new HashMap<>();
    private int tick;

    @Test
    void theLargestPayloadFitsTheClientboundLimit() {
        assertEquals(288_583, EntityValues.MAX_ENTRY_BYTES);
        assertEquals(288_585, EntityValues.MAX_PAYLOAD_BYTES);
        assertTrue(EntityValues.MAX_PAYLOAD_BYTES + LENGTH_PREFIX_BYTES < CLIENTBOUND_LIMIT);
    }

    /**
     * Alex tracks five players, each with 36 long-named items of 300 enchantments and 300 modifiers, every effect and every attribute,
     * and a mob with every effect and attribute. Each payload stays under the limit, and every value arrives whole.
     */
    @Test
    void theWorstCaseSplitsIntoPayloadsUnderTheLimitAndLosesNothing() {
        FakeEntity alex = server.player(ALEX, 1);
        fill(alex);
        rules.subscribe(ALEX, true, true, out);
        List<FakeEntity> sources = new ArrayList<>(List.of(alex));
        for (int id = 2; id <= 6; id++) {
            FakeEntity other = server.entity(id, ReadRules.PLAYER);
            fill(other);
            other.stats = new int[] {20, Float.floatToRawIntBits(5.5f), 30, Float.floatToRawIntBits(0.25f), id};
            String longName = "\uD83D\uDE00".repeat(15000);
            List<ItemValue.Enchantment> enchantments = IntStream.range(0, 300).mapToObj(i -> new ItemValue.Enchantment(i, 5)).toList();
            List<ItemValue.Modifier> modifiers = IntStream.range(0, 300).mapToObj(i -> new ItemValue.Modifier(i, 1.5, 2, 3)).toList();
            for (int slot = 0; slot < GameMessages.INVENTORY_SLOTS; slot++) {
                other.inventory[slot] = new FakeStack(new ItemValue(slot + 1, 64, longName.getBytes(StandardCharsets.UTF_8), 1, 1561,
                        enchantments, modifiers));
            }
            rules.track(ALEX, id, true);
            sources.add(other);
        }
        FakeEntity zombie = server.entity(7, ReadRules.MOB);
        fill(zombie);
        zombie.target = 1;
        rules.track(ALEX, 7, true);
        sources.add(zombie);

        int largest = 0;
        int ticks = 0;
        for (boolean sent = true; sent; ticks++) {
            tick(true, true);
            List<byte[]> bodies = out.take(ALEX);
            assertTrue(bodies.size() <= ReadRules.MAX_PAYLOADS, bodies.size() + " payloads in one tick");
            for (byte[] body : bodies) {
                largest = Math.max(largest, body.length);
                assertTrue(body.length <= EntityValues.MAX_PAYLOAD_BYTES, "a payload of " + body.length + " bytes");
                EntityValues.read(body, client(ALEX));
            }
            sent = !bodies.isEmpty();
        }
        // A player's entry alone passes the split, so each goes in a payload of its own, four a tick.
        assertEquals(2 + 288_579, largest);
        assertEquals(3, ticks);
        for (FakeEntity source : sources) {
            EntityValues.Values values = client(ALEX).get(source.id);
            assertArrayEquals(source.effects, values.effects);
            assertArrayEquals(source.attributeIds, values.attributeIds);
            assertArrayEquals(source.attributeValues, values.attributeValues);
            if (source.kind == ReadRules.PLAYER && source != alex) {
                assertArrayEquals(source.stats, values.stats);
                for (int slot = 0; slot < GameMessages.INVENTORY_SLOTS; slot++) {
                    assertSameItem(source.inventory[slot].item, values.inventory[slot]);
                }
            }
        }
        assertEquals(1, client(ALEX).get(7).target);
        // Alex's own stats and inventory are the client's already.
        assertNull(client(ALEX).get(1).stats);
        ItemValue arrived = client(ALEX).get(2).inventory[0];
        assertEquals(GameMessages.MAX_NAME_BYTES, arrived.name().length);
        assertEquals(ItemValue.MAX_ENTRIES, arrived.enchantments().size());
        assertEquals(ItemValue.MAX_ENTRIES, arrived.modifiers().size());
    }

    @Test
    void aSubscriberHearsOfItselfAndWhatItTracksAndOfOtherPlayersOnlyWhatTheServerLets() {
        FakeEntity alex = server.player(ALEX, 1);
        alex.effects = new int[] {3, 0, 500};
        FakeEntity steve = server.player(STEVE, 2);
        steve.effects = new int[] {4, 1, -1};
        steve.attributeIds = new int[] {7};
        steve.attributeValues = new double[] {20};
        steve.inventory[0] = stack(9);
        FakeEntity pig = server.entity(3, ReadRules.LIVING);
        pig.effects = new int[] {5, 0, 900};
        FakeEntity cow = server.entity(4, ReadRules.LIVING);
        cow.effects = new int[] {6, 0, 900};
        rules.track(ALEX, 2, true);
        rules.track(ALEX, 3, true);
        // Steve tracks the cow, but has not subscribed.
        rules.track(STEVE, 4, true);
        rules.subscribe(ALEX, true, true, out);
        assertEquals(List.of(ALEX + " true"), out.states);

        tick(true, false);
        Int2ObjectMap<EntityValues.Values> heard = receive(ALEX);
        assertEquals(List.of(1, 2, 3), heard.keySet().intStream().sorted().boxed().toList());
        assertArrayEquals(new int[] {3, 0, 500}, heard.get(1).effects);
        assertArrayEquals(new int[] {5, 0, 900}, heard.get(3).effects);
        // Steve's attributes are anyone's to know; his effects, stats and inventory are not.
        assertArrayEquals(new int[] {7}, heard.get(2).attributeIds);
        assertNull(heard.get(2).effects);
        assertNull(heard.get(2).stats);
        assertNull(heard.get(2).inventory);
        assertTrue(out.take(STEVE).isEmpty());

        // The owner lets players read each other: Alex is told, and hears all of Steve.
        tick(true, true);
        assertEquals(List.of(ALEX + " true", ALEX + " true"), out.states);
        heard = receive(ALEX);
        assertArrayEquals(new int[] {4, 1, -1}, heard.get(2).effects);
        assertNotNull(heard.get(2).stats);
        assertEquals(9, heard.get(2).inventory[0].id());

        // serverValues off stops everything, even a change.
        alex.effects = new int[0];
        tick(false, true);
        assertEquals(ALEX + " false", out.states.getLast());
        assertTrue(out.take(ALEX).isEmpty());
        tick(false, true);
        assertTrue(out.take(ALEX).isEmpty());
    }

    @Test
    void aMobsTargetIsKnownOnlyWhenTheSubscriberTracksItOrIsIt() {
        server.player(ALEX, 1);
        FakeEntity zombie = server.entity(5, ReadRules.MOB);
        server.entity(6, ReadRules.LIVING);
        server.entity(7, ReadRules.LIVING);
        rules.track(ALEX, 5, true);
        rules.track(ALEX, 6, true);
        rules.subscribe(ALEX, true, true, out);
        zombie.target = 7;
        tick(true, false);
        assertEquals(-1, receive(ALEX).get(5).target);
        zombie.target = 6;
        tick(true, false);
        assertEquals(6, receive(ALEX).get(5).target);
        zombie.target = 1;
        tick(true, false);
        assertEquals(1, receive(ALEX).get(5).target);
    }

    @Test
    void aValueGoesOnceAndARunningEffectIsNotSentAgain() {
        server.player(ALEX, 1);
        FakeEntity pig = server.entity(4, ReadRules.LIVING);
        pig.effects = new int[] {5, 0, 900};
        pig.attributeIds = new int[] {7};
        pig.attributeValues = new double[] {10};
        rules.track(ALEX, 4, true);
        rules.subscribe(ALEX, true, true, out);
        tick(true, false);
        assertEquals(1, out.take(ALEX).size());
        for (int i = 0; i < 20; i++) {
            tick(true, false);
            assertTrue(out.take(ALEX).isEmpty());
        }
        // A new effect goes the next tick; an attribute change waits for the pig's turn of the rota.
        pig.effects = new int[] {5, 0, 900, 8, 1, 1200};
        pig.attributeValues = new double[] {12};
        tick(true, false);
        assertEquals(EntityValues.EFFECTS, groups(out.take(ALEX).getFirst()));
        int waited = 0;
        while (out.take(ALEX).isEmpty()) {
            tick(true, false);
            waited++;
        }
        assertTrue(waited <= EntityStates.ROTA_TICKS, "waited " + waited + " ticks");
    }

    @Test
    void anInventorySendsOnlyTheSlotsWhoseItemsChanged() {
        server.player(ALEX, 1);
        FakeEntity steve = server.player(STEVE, 2);
        steve.inventory[0] = stack(9);
        rules.track(ALEX, 2, true);
        rules.subscribe(ALEX, true, true, out);
        tick(true, true);
        assertEquals(GameMessages.INVENTORY_SLOTS, server.items);
        assertEquals(9, receive(ALEX).get(2).inventory[0].id());
        // A new object of the same items sends nothing; a new item sends its slot alone.
        steve.inventory[0] = stack(9);
        tick(true, true);
        assertTrue(out.take(ALEX).isEmpty());
        steve.inventory[3] = stack(10);
        tick(true, true);
        assertEquals(GameMessages.INVENTORY_SLOTS + 1, server.items);
        byte[] body = out.take(ALEX).getFirst();
        assertEquals(EntityValues.INVENTORY, groups(body));
        assertEquals(1, body[7]);
        assertEquals(3, body[8]);
    }

    @Test
    void manySmallEntriesSplitByCountAndTheRestGoFirstNextTick() {
        server.player(ALEX, 1);
        rules.subscribe(ALEX, true, true, out);
        int pigs = ReadRules.MAX_ENTRIES * ReadRules.MAX_PAYLOADS + 50;
        for (int id = 2; id < 2 + pigs; id++) {
            server.entity(id, ReadRules.LIVING).effects = new int[] {5, 0, id};
            rules.track(ALEX, id, true);
        }
        tick(true, false);
        List<byte[]> first = out.take(ALEX);
        assertEquals(ReadRules.MAX_PAYLOADS, first.size());
        for (byte[] body : first) {
            assertTrue(entries(body) <= ReadRules.MAX_ENTRIES);
            EntityValues.read(body, client(ALEX));
        }
        tick(true, false);
        for (byte[] body : out.take(ALEX)) {
            EntityValues.read(body, client(ALEX));
        }
        for (int id = 2; id < 2 + pigs; id++) {
            assertArrayEquals(new int[] {5, 0, id}, client(ALEX).get(id).effects, "pig " + id);
        }
    }

    @Test
    void anEntityNoLongerTrackedIsNotHeardOf() {
        server.player(ALEX, 1);
        FakeEntity pig = server.entity(3, ReadRules.LIVING);
        FakeEntity cow = server.entity(4, ReadRules.LIVING);
        rules.track(ALEX, 3, true);
        rules.track(ALEX, 4, true);
        rules.subscribe(ALEX, true, true, out);
        tick(true, false);
        receive(ALEX);
        rules.track(ALEX, 3, false);
        pig.effects = new int[] {5, 0, 900};
        cow.effects = new int[] {5, 0, 900};
        tick(true, false);
        assertEquals(List.of(4), receive(ALEX).keySet().intStream().boxed().toList());
        rules.logout(ALEX);
        cow.effects = new int[0];
        tick(true, false);
        assertTrue(out.take(ALEX).isEmpty());
    }

    @Test
    void aBodyThatLiesAboutItsSizeIsRefusedBeforeItAllocates() {
        Int2ObjectMap<EntityValues.Values> into = new Int2ObjectOpenHashMap<>();
        // More entries than a payload holds.
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(body(b -> b.putShort((short) 65)), into));
        // 1024 effects claimed in a body of none.
        assertThrows(IllegalArgumentException.class,
                () -> EntityValues.read(body(b -> b.putShort((short) 1).putInt(3).put((byte) 1).putShort((short) 1024)), into));
        // More effects than the cap.
        assertThrows(IllegalArgumentException.class,
                () -> EntityValues.read(body(b -> b.putShort((short) 1).putInt(3).put((byte) 1).putShort((short) 1025)), into));
        // An inventory slot past the 36th.
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(
                body(b -> b.putShort((short) 1).putInt(3).put((byte) EntityValues.INVENTORY).put((byte) 1).put((byte) 36).put((byte) 0)),
                into));
        // A name past the cap.
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(body(b -> b.putShort((short) 1).putInt(3)
                .put((byte) EntityValues.INVENTORY).put((byte) 1).put((byte) 0).put((byte) 1).putInt(1).putInt(1).putShort((short) 257)
                .put(new byte[257]).putInt(0).putInt(0).put((byte) 0).put((byte) 0)), into));
        // A group nobody knows, and bytes after the last entry.
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(body(b -> b.putShort((short) 1).putInt(3).put((byte) 32)), into));
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(body(b -> b.putShort((short) 0).put((byte) 0)), into));
        // A body that ends inside an entry.
        assertThrows(IllegalArgumentException.class, () -> EntityValues.read(body(b -> b.putShort((short) 1).putInt(3)), into));
    }

    /** A tick in which nothing changed, of a subscriber tracking 500 entities, costs no allocation. */
    @Test
    void theSavedDataLimitLetsEightThroughAtOnceAndFourASecondAfter() {
        rules.subscribe(ALEX, true, true, out);
        for (int i = 0; i < ReadRules.SAVED_DATA_BURST; i++) {
            assertEquals(ReadRules.ANSWER, askAt(0, 1), "request " + i + " at once");
        }
        assertEquals(ReadRules.REFUSE, askAt(0, 1));
        assertEquals(ReadRules.REFUSE, askAt(4, 1));
        int answered = 0;
        // Asked every tick for 20 seconds, past the burst.
        for (int at = 5; at < 5 + 20 * 20; at++) {
            answered += askAt(at, 1) == ReadRules.ANSWER ? 1 : 0;
        }
        assertEquals(4 * 20, answered);
    }

    @Test
    void savedDataGoesOnlyToASubscriberAboutItselfOrWhatItTracksAndAnotherPlayersOnlyThroughTheGate() {
        assertEquals(ReadRules.IGNORE, savedData(1, false, true, true), "before Alex subscribes");
        rules.subscribe(ALEX, true, true, out);
        assertEquals(ReadRules.IGNORE, savedData(1, false, false, true), "with serverValues off");
        assertEquals(ReadRules.ANSWER, savedData(1, true, true, false), "Alex's own, a player's without the gate");
        rules.track(ALEX, 5, true);
        rules.track(ALEX, 6, true);
        assertEquals(ReadRules.ANSWER, savedData(5, false, true, false), "a tracked mob");
        assertEquals(ReadRules.REFUSE, savedData(6, true, true, false), "Steve, with the gate off");
        assertEquals(ReadRules.ANSWER, savedData(6, true, true, true), "Steve, with the gate on");
        for (int id : new int[] {7, -1, Integer.MIN_VALUE}) {
            assertEquals(ReadRules.REFUSE, savedData(id, false, true, true), "untracked id " + id);
        }
        rules.track(ALEX, 5, false);
        assertEquals(ReadRules.REFUSE, savedData(5, false, true, true), "a mob no longer tracked");
        rules.subscribe(ALEX, false, true, out);
        assertEquals(ReadRules.IGNORE, savedData(1, false, true, true), "after Alex unsubscribes");
    }

    @Test
    void aStillTickAllocatesNothing() {
        server.player(ALEX, 1);
        rules.subscribe(ALEX, true, true, out);
        for (int id = 2; id < 502; id++) {
            FakeEntity pig = server.entity(id, ReadRules.MOB);
            pig.effects = new int[] {5, 0, 900};
            pig.attributeIds = new int[] {7, 8, 9};
            pig.attributeValues = new double[] {10, 0.25, id};
            pig.target = 1;
            rules.track(ALEX, id, true);
        }
        for (int i = 0; i < 20; i++) {
            tick(true, false);
            out.take(ALEX);
        }
        var threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads instanceof com.sun.management.ThreadMXBean, "this JVM counts no allocations");
        var counter = (com.sun.management.ThreadMXBean) threads;
        assumeTrue(counter.isThreadAllocatedMemorySupported(), "this JVM counts no allocations");
        long before = counter.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            tick(true, false);
        }
        long allocated = counter.getCurrentThreadAllocatedBytes() - before;
        assertTrue(out.take(ALEX).isEmpty());
        assertTrue(allocated < 2000, "ten still ticks allocated " + allocated + " bytes");
    }

    /** Alex, entity 1, asks for the saved data of entity {@code id} at {@code at}, about a mob, with both settings on. */
    private int askAt(int at, int id) {
        return rules.savedData(ALEX, 1, id, false, at, true, true);
    }

    /** Alex, entity 1, asks for the saved data of entity {@code id}, far enough after the last ask that the limit has room. */
    private int savedData(int id, boolean ofPlayer, boolean serverValues, boolean otherPlayers) {
        tick += ReadRules.TICKS_PER_SAVED_DATA * ReadRules.SAVED_DATA_BURST;
        return rules.savedData(ALEX, 1, id, ofPlayer, tick, serverValues, otherPlayers);
    }

    private void tick(boolean serverValues, boolean otherPlayers) {
        rules.tick(tick++, serverValues, otherPlayers, server, out);
    }

    private Int2ObjectMap<EntityValues.Values> client(UUID player) {
        return clients.computeIfAbsent(player, key -> new Int2ObjectOpenHashMap<>());
    }

    /** What {@code player} heard since the last call, read into a fresh map. */
    private Int2ObjectMap<EntityValues.Values> receive(UUID player) {
        Int2ObjectMap<EntityValues.Values> heard = new Int2ObjectOpenHashMap<>();
        for (byte[] body : out.take(player)) {
            EntityValues.read(body, heard);
        }
        return heard;
    }

    /** Every effect and every attribute. */
    private static void fill(FakeEntity entity) {
        entity.effects = new int[EntityValues.EFFECT_INTS * EntityStates.MAX_EFFECTS];
        for (int i = 0; i < EntityStates.MAX_EFFECTS; i++) {
            entity.effects[3 * i] = i;
            entity.effects[3 * i + 1] = i % 256;
            entity.effects[3 * i + 2] = i * 20;
        }
        entity.attributeIds = IntStream.range(0, EntityStates.MAX_ATTRIBUTES).toArray();
        entity.attributeValues = IntStream.range(0, EntityStates.MAX_ATTRIBUTES).asDoubleStream().map(i -> i / 4).toArray();
    }

    private static FakeStack stack(int id) {
        return new FakeStack(new ItemValue(id, 1, new byte[0], 0, 0, List.of(), List.of()));
    }

    private static void assertSameItem(ItemValue expected, ItemValue actual) {
        assertEquals(expected.id(), actual.id());
        assertEquals(expected.count(), actual.count());
        assertArrayEquals(expected.name(), actual.name());
        assertEquals(expected.damage(), actual.damage());
        assertEquals(expected.maxDamage(), actual.maxDamage());
        assertEquals(expected.enchantments(), actual.enchantments());
        assertEquals(expected.modifiers(), actual.modifiers());
    }

    private static int entries(byte[] body) {
        return Short.toUnsignedInt(ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getShort());
    }

    /** The first entry's groups. */
    private static int groups(byte[] body) {
        return body[6];
    }

    private static byte[] body(java.util.function.Consumer<ByteBuffer> write) {
        ByteBuffer buffer = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        write.accept(buffer);
        byte[] bytes = new byte[buffer.position()];
        buffer.flip().get(bytes);
        return bytes;
    }

    private static final class FakeEntity {
        final int id;
        final int kind;
        int[] effects = new int[0];
        int[] attributeIds = new int[0];
        double[] attributeValues = new double[0];
        int target = -1;
        int[] stats = new int[EntityValues.STATS_INTS];
        final FakeStack[] inventory = new FakeStack[GameMessages.INVENTORY_SLOTS];

        FakeEntity(int id, int kind) {
            this.id = id;
            this.kind = kind;
            Arrays.fill(inventory, EMPTY);
        }
    }

    private static final FakeStack EMPTY = new FakeStack(null);

    /** A stack, compared by its object as Minecraft's are. */
    private static final class FakeStack {
        final ItemValue item;

        FakeStack(ItemValue item) {
            this.item = item;
        }
    }

    /** The server's entities, read with no allocation, so a tick's allocations are the rules' own. */
    private static final class FakeServer implements ReadRules.Reader {
        final Map<UUID, Integer> players = new HashMap<>();
        final Int2ObjectOpenHashMap<FakeEntity> entities = new Int2ObjectOpenHashMap<>();
        FakeEntity at;
        /** How many items the rules asked for. */
        int items;

        FakeEntity player(UUID player, int id) {
            players.put(player, id);
            return entity(id, ReadRules.PLAYER);
        }

        FakeEntity entity(int id, int kind) {
            FakeEntity entity = new FakeEntity(id, kind);
            entities.put(id, entity);
            return entity;
        }

        @Override
        public int subscriber(UUID player) {
            Integer id = players.get(player);
            return id == null ? -1 : id;
        }

        @Override
        public int entity(int id) {
            at = entities.get(id);
            return at == null ? ReadRules.NONE : at.kind;
        }

        @Override
        public int effects(int[] effects) {
            System.arraycopy(at.effects, 0, effects, 0, at.effects.length);
            return at.effects.length / EntityValues.EFFECT_INTS;
        }

        @Override
        public int attributes(int[] ids, double[] values) {
            System.arraycopy(at.attributeIds, 0, ids, 0, at.attributeIds.length);
            System.arraycopy(at.attributeValues, 0, values, 0, at.attributeValues.length);
            return at.attributeIds.length;
        }

        @Override
        public int target() {
            return at.target;
        }

        @Override
        public void stats(int[] stats) {
            System.arraycopy(at.stats, 0, stats, 0, stats.length);
        }

        @Override
        public void inventory(Object[] stacks, int[] counts, int[] damages) {
            for (int slot = 0; slot < GameMessages.INVENTORY_SLOTS; slot++) {
                FakeStack stack = at.inventory[slot];
                stacks[slot] = stack;
                counts[slot] = stack.item == null ? 0 : stack.item.count();
                damages[slot] = stack.item == null ? 0 : stack.item.damage();
            }
        }

        @Override
        public boolean sameItem(Object sent, Object now) {
            ItemValue was = ((FakeStack) sent).item;
            ItemValue is = ((FakeStack) now).item;
            return was == null ? is == null : is != null && was.id() == is.id();
        }

        @Override
        public ItemValue item(Object stack) {
            items++;
            return ((FakeStack) stack).item;
        }
    }

    private static final class FakeOut implements ReadRules.Out {
        final Map<UUID, List<byte[]>> bodies = new HashMap<>();
        final List<String> states = new ArrayList<>();

        @Override
        public void state(UUID player, boolean serverValues) {
            states.add(player + " " + serverValues);
        }

        @Override
        public void values(UUID player, byte[] body) {
            bodies.computeIfAbsent(player, key -> new ArrayList<>()).add(body);
        }

        /** The bodies {@code player} got since the last call. */
        List<byte[]> take(UUID player) {
            List<byte[]> taken = bodies.remove(player);
            return taken == null ? List.of() : taken;
        }
    }
}
