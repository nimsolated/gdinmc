package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** EntityStates against a fake reader: what each scan sends for entities that come, change, stay still and go. */
class EntityStatesTest {

    /** Facing north, the game's axes are the world's, and its origin is the world's. */
    private static final Placement NORTH = new Placement(0, 0, 0, 180);
    private static final int ALL_GROUPS = GameMessages.SPAWN | GameMessages.MOVE | GameMessages.STATE | GameMessages.LINKS
            | GameMessages.NAME;
    private static final int LIVING_GROUPS = GameMessages.LIVING | GameMessages.EQUIPMENT | GameMessages.ATTRIBUTES;

    private final FakeReader reader = new FakeReader();
    /** The game's regions, none until a test asks for some. */
    private final BlockCells cells = new BlockCells(NORTH);
    private ByteBuffer out = ByteBuffer.allocate(64);

    @Test
    void theFirstScanSendsEveryEntityWhole() {
        EntityStates states = new EntityStates(NORTH);
        reader.entities.add(entity(1, GameMessages.KIND_ENTITY));
        reader.entities.add(entity(2, GameMessages.KIND_LIVING));
        reader.entities.add(entity(3, GameMessages.KIND_PLAYER));
        reader.entities.add(entity(4, GameMessages.KIND_ITEM));
        assertEquals(List.of(List.of(1, ALL_GROUPS), List.of(2, ALL_GROUPS | LIVING_GROUPS),
                List.of(3, ALL_GROUPS | LIVING_GROUPS | GameMessages.PLAYER), List.of(4, ALL_GROUPS | GameMessages.STACK)),
                masks(scan(states)));
    }

    @Test
    void aNewPlayerAndAnEntityGoneMatchTheExample() throws IOException {
        EntityStates states = new EntityStates(NORTH);
        reader.entities.add(entity(3, GameMessages.KIND_ENTITY));
        scan(states);
        FakeEntity steve = entity(5, GameMessages.KIND_PLAYER);
        steve.uuidMost = 0x0011223344556677L;
        steve.uuidLeast = 0x8899aabbccddeeffL;
        steve.type = 6;
        steve.move = new double[] {1.5, 0, -2.25, 0.25, 0, -0.125, 90, -30, 45};
        int[] v = steve.values;
        v[EntityStates.FLAGS] = GameMessages.FLAG_ON_GROUND | GameMessages.FLAG_SPRINTING | GameMessages.FLAG_OWNER;
        v[EntityStates.POSE] = 7;
        v[EntityStates.WIDTH] = Float.floatToRawIntBits(0.6f);
        v[EntityStates.HEIGHT] = Float.floatToRawIntBits(1.8f);
        v[EntityStates.AIR] = 300;
        v[EntityStates.VEHICLE] = -1;
        v[EntityStates.LEASH_HOLDER] = -1;
        v[EntityStates.HEALTH] = Float.floatToRawIntBits(20);
        v[EntityStates.MAX_HEALTH] = Float.floatToRawIntBits(20);
        v[EntityStates.ABSORPTION] = Float.floatToRawIntBits(4);
        v[EntityStates.ARMOR] = 7;
        v[EntityStates.ARROWS] = 2;
        v[EntityStates.GAME_MODE] = 8;
        v[EntityStates.KNOWN] = GameMessages.KNOWN_STATS | GameMessages.KNOWN_SLOT;
        v[EntityStates.HUNGER] = 18;
        v[EntityStates.SATURATION] = Float.floatToRawIntBits(5.5f);
        v[EntityStates.XP_LEVEL] = 30;
        v[EntityStates.XP_PROGRESS] = Float.floatToRawIntBits(0.5f);
        v[EntityStates.SELECTED_SLOT] = 4;
        steve.passengers = new int[] {9};
        steve.name = "Steve";
        steve.playerName = "Steve";
        // As in Minecraft, the main hand holds the selected slot's stack.
        FakeStack sword = new FakeStack(9, 1, 5);
        steve.equipment[0] = sword;
        steve.inventory = emptySlots(GameMessages.INVENTORY_SLOTS);
        steve.inventory[4] = sword;
        steve.attributeIds = new int[] {14};
        steve.attributeValues = new double[] {0.1};
        reader.entities.set(0, steve);
        assertArrayEquals(example("entities"), bytes(scan(states)));
    }

    @Test
    void aSecondScanWithNoChangeWritesNoMessage() {
        EntityStates states = new EntityStates(NORTH);
        reader.entities.add(entity(1, GameMessages.KIND_PLAYER));
        reader.entities.add(entity(2, GameMessages.KIND_LIVING));
        scan(states);
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            assertEquals(0, scan(states).remaining());
        }
    }

    @Test
    void aMovedEntitySendsOnlyMove() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        reader.entities.add(pig);
        reader.entities.add(entity(2, GameMessages.KIND_LIVING));
        scan(states);
        pig.move[0] += 0.5;
        assertEquals(List.of(List.of(1, GameMessages.MOVE)), masks(scan(states)));
    }

    @Test
    void eachChangedGroupIsSentAlone() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity player = entity(1, GameMessages.KIND_PLAYER);
        reader.entities.add(player);
        scan(states);
        player.values[EntityStates.FLAGS] = GameMessages.FLAG_DEAD;
        assertEquals(List.of(List.of(1, GameMessages.STATE)), masks(scan(states)));
        player.passengers = new int[] {7};
        assertEquals(List.of(List.of(1, GameMessages.LINKS)), masks(scan(states)));
        player.values[EntityStates.HEALTH] = Float.floatToRawIntBits(3);
        assertEquals(List.of(List.of(1, GameMessages.LIVING)), masks(scan(states)));
        player.values[EntityStates.HUNGER] = 4;
        assertEquals(List.of(List.of(1, GameMessages.PLAYER)), masks(scan(states)));
    }

    @Test
    void anUnchangedStackAsksTheReaderForNoItem() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity owner = entity(1, GameMessages.KIND_PLAYER);
        owner.equipment[0] = new FakeStack(9, 1, 5);
        owner.inventory = emptySlots(GameMessages.INVENTORY_SLOTS);
        reader.entities.add(owner);
        FakeEntity apples = entity(2, GameMessages.KIND_ITEM);
        apples.stack = new FakeStack(20, 3, 0);
        reader.entities.add(apples);
        scan(states);
        // The first scan builds every slot's value: the Owner's equipment and inventory, and the apples.
        assertEquals(GameMessages.EQUIPMENT_SLOTS + GameMessages.INVENTORY_SLOTS + 1, reader.items);
        reader.items = 0;
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            assertEquals(0, scan(states).remaining());
        }
        assertEquals(List.of(0, 0), List.of(reader.items, reader.sameItems));
    }

    @Test
    void aNewStackOfTheSameItemsSendsNothing() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        pig.equipment[2] = new FakeStack(30, 1, 0);
        reader.entities.add(pig);
        scan(states);
        pig.equipment[2] = new FakeStack(30, 1, 0);
        assertEquals(0, scan(states).remaining());
        assertEquals(1, reader.sameItems);
    }

    @Test
    void aChangedCountOrDamageSendsOnlyItsSlot() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity zombie = entity(1, GameMessages.KIND_LIVING);
        FakeStack sword = new FakeStack(9, 1, 5);
        zombie.equipment[0] = sword;
        zombie.equipment[5] = new FakeStack(31, 1, 0);
        reader.entities.add(zombie);
        scan(states);
        // Changed in place, as a stack that wears, so the object is the one sent.
        sword.damage = 6;
        List<Entry> worn = entries(scan(states));
        assertEquals(List.of(1, GameMessages.EQUIPMENT), List.of(worn.getFirst().id(), worn.getFirst().mask()));
        assertEquals(List.of(0), worn.getFirst().slots());
        zombie.equipment[5] = new FakeStack(31, 2, 0);
        assertEquals(List.of(5), entries(scan(states)).getFirst().slots());
        assertEquals(0, reader.sameItems);
    }

    @Test
    void theFirstInventorySendsEverySlotAndALaterOneOnlyTheSlotThatChanged() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity owner = entity(1, GameMessages.KIND_PLAYER);
        owner.inventory = emptySlots(GameMessages.INVENTORY_SLOTS);
        reader.entities.add(owner);
        Entry first = entries(scan(states)).getFirst();
        assertTrue((first.mask() & GameMessages.INVENTORY) != 0);
        assertEquals(IntStream.range(0, GameMessages.INVENTORY_SLOTS).boxed().toList(), first.inventory());
        owner.inventory[4] = new FakeStack(1, 7, 0);
        Entry later = entries(scan(states)).getFirst();
        assertEquals(GameMessages.INVENTORY, later.mask());
        assertEquals(List.of(4), later.inventory());
    }

    @Test
    void aDroppedItemSendsItsStackWhenItChanges() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity apples = entity(1, GameMessages.KIND_ITEM);
        apples.stack = new FakeStack(20, 3, 0);
        reader.entities.add(apples);
        scan(states);
        apples.stack = new FakeStack(20, 2, 0);
        assertEquals(List.of(List.of(1, GameMessages.STACK)), masks(scan(states)));
    }

    @Test
    void anAttributeChangeWaitsForItsTurnOfTheRota() {
        EntityStates states = new EntityStates(NORTH);
        // Scan 1 reads it whole, and id 4's turn comes on scan 4.
        FakeEntity pig = entity(4, GameMessages.KIND_LIVING);
        pig.attributeIds = new int[] {14};
        pig.attributeValues = new double[] {0.25};
        reader.entities.add(pig);
        scan(states);
        pig.attributeValues = new double[] {0.3};
        assertEquals(0, scan(states).remaining());
        assertEquals(0, scan(states).remaining());
        assertEquals(List.of(List.of(4, GameMessages.ATTRIBUTES)), masks(scan(states)));
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            assertEquals(0, scan(states).remaining());
        }
    }

    @Test
    void effectsAndATargetGoOnlyOnceTheServerSentThemAndThenOnlyWhenTheyChange() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity zombie = entity(4, GameMessages.KIND_LIVING);
        reader.entities.add(zombie);
        scan(states);
        assertEquals(0, scan(states).remaining());
        // Slowness, amplifier 2, ends at tick 900. The same effects again, from a new array, send nothing.
        zombie.effects = new int[] {7, 2, 900};
        zombie.values[EntityStates.TARGET_ID] = 1;
        assertEquals(List.of(List.of(4, GameMessages.EFFECTS | GameMessages.TARGET)), masks(scan(states)));
        zombie.effects = new int[] {7, 2, 900};
        assertEquals(0, scan(states).remaining());
        // An effect that ended leaves an empty set, which the game must hear; a lost target goes as -1.
        zombie.effects = new int[0];
        zombie.values[EntityStates.TARGET_ID] = -1;
        assertEquals(List.of(List.of(4, GameMessages.EFFECTS | GameMessages.TARGET)), masks(scan(states)));
        // A reader with nothing from the server keeps what was sent.
        zombie.effects = null;
        assertEquals(0, scan(states).remaining());
    }

    @Test
    void theServersValuesMatchTheExample() throws IOException {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity zombie = entity(4, GameMessages.KIND_LIVING);
        reader.entities.add(zombie);
        scan(states);
        zombie.effects = new int[] {15, 2, 700, 16, 0, -1};
        zombie.values[EntityStates.TARGET_ID] = 5;
        assertArrayEquals(example("server_values"), bytes(scan(states)));
    }

    @Test
    void anEntityNotSeenSendsGoneAndItsRowGoesToTheNextNewOne() {
        EntityStates states = new EntityStates(NORTH);
        reader.entities.add(entity(1, GameMessages.KIND_LIVING));
        reader.entities.add(entity(2, GameMessages.KIND_LIVING));
        scan(states);
        reader.entities.remove(0);
        assertEquals(List.of(List.of(1, GameMessages.GONE)), masks(scan(states)));
        reader.entities.add(entity(3, GameMessages.KIND_ITEM));
        assertEquals(List.of(List.of(3, ALL_GROUPS | GameMessages.STACK)), masks(scan(states)));
        assertEquals(2, states.rows());
    }

    @Test
    void positionAndVelocityAreInTheGameSpaceForEachFacing() {
        for (int turns = 0; turns < 4; turns++) {
            Placement placement = new Placement(10.5, -60, -3.2, turns * 90f);
            EntityStates states = new EntityStates(placement);
            FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
            pig.move = new double[] {12.25, -59, -7.5, 0.25, 0.5, -0.125, 0, 0, 0};
            reader.entities.clear();
            reader.entities.add(pig);
            double[] position = {12.25, -59, -7.5};
            placement.toGame(position);
            double[] velocity = {5, 10, -2.5};
            placement.turnToGame(velocity);
            float[] move = moves(scan(states)).getFirst();
            for (int i = 0; i < 3; i++) {
                assertEquals((float) position[i], move[i], "turns " + turns);
                assertEquals((float) velocity[i], move[3 + i], "turns " + turns);
            }
        }
    }

    @Test
    void aChangeBelowF32SendsNothing() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        pig.move[0] = 1;
        reader.entities.add(pig);
        scan(states);
        pig.move[0] = 1 + 1e-12;
        pig.move[6] = 1e-50;
        assertEquals(0, scan(states).remaining());
    }

    @Test
    void theMessageSplitsPastTheCapAndKeepsEveryEntry() {
        EntityStates states = new EntityStates(NORTH);
        // Each pig's entry is 380 bytes with its name cut to 256.
        String longName = "n".repeat(1000);
        for (int id = 0; id < 1500; id++) {
            FakeEntity pig = entity(id, GameMessages.KIND_LIVING);
            pig.name = longName;
            reader.entities.add(pig);
        }
        ByteBuffer messages = scan(states);
        List<Integer> sizes = new ArrayList<>();
        while (messages.hasRemaining()) {
            int length = messages.getInt(messages.position());
            sizes.add(Messages.LENGTH_BYTES + length);
            messages.position(messages.position() + Messages.LENGTH_BYTES + length);
        }
        assertEquals(3, sizes.size());
        for (int size : sizes) {
            assertTrue(size <= GameMessages.ENTITIES_SPLIT_BYTES + 2000, "a message of " + size + " bytes");
        }
        assertEquals(1500, masks(messages.rewind()).size());
    }

    @Test
    void aLongNameArrivesCutToMaxNameBytesAtAWholeCharacter() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        // 60000 bytes of three-byte characters, so byte 256 falls inside the 86th. text() checks the custom name.
        pig.name = "\u20ac".repeat(20000);
        pig.customName = "\u20ac".repeat(20000);
        reader.entities.add(pig);
        assertEquals("\u20ac".repeat(85), entries(scan(states)).get(0).name());
    }

    @Test
    void theLargestEntryAnOwnerCanMakeDecodesAndFitsTheGamesCap() throws IOException {
        EntityStates states = new EntityStates(NORTH);
        // 60000 bytes of four-byte characters, so a name cut whole is 256 bytes, the most it can be.
        String longName = "\uD83D\uDE00".repeat(15000);
        FakeEntity owner = entity(1, GameMessages.KIND_PLAYER);
        owner.values[EntityStates.FLAGS] = GameMessages.FLAG_OWNER;
        owner.name = longName;
        owner.customName = longName;
        owner.playerName = longName;
        owner.passengers = IntStream.range(2, 2 + EntityStates.MAX_PASSENGERS).toArray();
        owner.attributeIds = IntStream.range(0, EntityStates.MAX_ATTRIBUTES).toArray();
        owner.attributeValues = new double[EntityStates.MAX_ATTRIBUTES];
        owner.effects = new int[3 * EntityStates.MAX_EFFECTS];
        // 300 enchantments and 300 modifiers, past what a byte counts, on each of the Owner's 42 slots.
        List<ItemValue.Enchantment> enchantments = Collections.nCopies(300, new ItemValue.Enchantment(10, 5));
        List<ItemValue.Modifier> modifiers = Collections.nCopies(300, new ItemValue.Modifier(11, 1, 12, 13));
        FakeStack big = new FakeStack(new ItemValue(9, 64, longName.getBytes(StandardCharsets.UTF_8), 1, 1561, enchantments, modifiers));
        Arrays.fill(owner.equipment, big);
        owner.inventory = new FakeStack[GameMessages.INVENTORY_SLOTS];
        Arrays.fill(owner.inventory, big);
        reader.entities.add(owner);
        ByteBuffer messages = scan(states);
        int length = messages.getInt(messages.position());
        assertEquals(Messages.LENGTH_BYTES + length, messages.remaining());
        // The message's type and count come before the entry. GameMessages.MAX_NAME_BYTES's doc counts the same number.
        assertEquals(334_987, length - 5);
        Entry entry = entries(messages).get(0);
        assertEquals(List.of(0, 1, 2, 3, 4, 5), entry.slots());
        assertEquals(IntStream.range(0, GameMessages.INVENTORY_SLOTS).boxed().toList(), entry.inventory());
        assertTrue(length <= gameIncomingCap(), "a message of " + length + " bytes");
    }

    @Test
    void aNameChangeWaitsForItsTurnOfTheRota() {
        EntityStates states = new EntityStates(NORTH);
        // Scan 1 reads it whole, and id 4's turn comes on scan 4.
        FakeEntity pig = entity(4, GameMessages.KIND_LIVING);
        reader.entities.add(pig);
        scan(states);
        pig.name = "Wilbur";
        pig.customName = "Wilbur";
        assertEquals(0, scan(states).remaining());
        assertEquals(0, scan(states).remaining());
        List<Entry> named = entries(scan(states));
        assertEquals(1, named.size());
        assertEquals(List.of(4, GameMessages.NAME), List.of(named.getFirst().id(), named.getFirst().mask()));
        assertEquals("Wilbur", named.getFirst().name());
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            assertEquals(0, scan(states).remaining());
        }
    }

    @Test
    void aNameMadeFromANewObjectWithTheSameTextSendsNothing() {
        EntityStates states = new EntityStates(NORTH);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        reader.entities.add(pig);
        scan(states);
        pig.name = new String("Pig");
        for (int i = 0; i < EntityStates.ROTA_TICKS; i++) {
            assertEquals(0, scan(states).remaining());
        }
    }

    @Test
    void theNearFlagFollowsTheHitboxAcrossARegionsEdgeWithOneStateEachWay() throws ProtocolException {
        EntityStates states = new EntityStates(NORTH);
        regions(0, 0, 0, 4, 4, 4);
        FakeEntity pig = entity(1, GameMessages.KIND_LIVING);
        pig.values[EntityStates.WIDTH] = Float.floatToRawIntBits(0.9f);
        pig.values[EntityStates.HEIGHT] = Float.floatToRawIntBits(0.9f);
        // From x 4.55 to 5.45, beside the region.
        pig.move = new double[] {5, 0, 2, 0, 0, 0, 0, 0, 0};
        reader.entities.add(pig);
        assertEquals(0, entries(scan(states)).getFirst().flags() & GameMessages.FLAG_NEAR);
        pig.move[0] = 4.3;
        List<Entry> crossed = entries(scan(states));
        assertEquals(List.of(List.of(1, GameMessages.MOVE | GameMessages.STATE)), masks(out));
        assertEquals(GameMessages.FLAG_NEAR, crossed.getFirst().flags());
        pig.move[0] = 4.4;
        assertEquals(List.of(List.of(1, GameMessages.MOVE)), masks(scan(states)));
        pig.move[0] = 5;
        List<Entry> left = entries(scan(states));
        assertEquals(List.of(List.of(1, GameMessages.MOVE | GameMessages.STATE)), masks(out));
        assertEquals(0, left.getFirst().flags());
    }

    @Test
    void anEntityOfNoSizeIsNeverNearAndSpawnCarriesTheBodyClass() throws ProtocolException {
        EntityStates states = new EntityStates(NORTH);
        regions(-4, -4, -4, 4, 4, 4);
        FakeEntity marker = entity(1, GameMessages.KIND_ENTITY);
        marker.body = EntityStates.BODY_DETECTED;
        FakeEntity pig = entity(2, GameMessages.KIND_LIVING);
        pig.body = EntityStates.BODY_SOLID;
        pig.values[EntityStates.WIDTH] = Float.floatToRawIntBits(0.9f);
        pig.values[EntityStates.HEIGHT] = Float.floatToRawIntBits(0.9f);
        reader.entities.add(marker);
        reader.entities.add(pig);
        List<Entry> spawned = entries(scan(states));
        assertEquals(List.of(EntityStates.BODY_DETECTED, EntityStates.BODY_SOLID), spawned.stream().map(Entry::body).toList());
        assertEquals(0, spawned.get(0).flags() & GameMessages.FLAG_NEAR);
        assertEquals(GameMessages.FLAG_NEAR, spawned.get(1).flags() & GameMessages.FLAG_NEAR);
    }

    /** Logs how long a scan of 2000 entities takes, for the PR's notes, and checks that a still entity costs no allocation. */
    @Test
    void twoThousandStillEntitiesAllocateNothing() {
        EntityStates states = new EntityStates(new Placement(100.5, 64, -200.5, 90));
        for (int id = 0; id < 2000; id++) {
            FakeEntity pig = entity(id, GameMessages.KIND_LIVING);
            pig.move = new double[] {id % 50, 64, id / 50.0, 0, 0, 0, id, 0, id};
            pig.equipment[0] = new FakeStack(9, 1, id);
            pig.attributeIds = new int[] {14, 15, 16};
            pig.attributeValues = new double[] {0.25, 10, id};
            reader.entities.add(pig);
        }
        long whole = System.nanoTime();
        scan(states);
        whole = System.nanoTime() - whole;
        // Warmed up first, as the client's scan is after its first seconds.
        long still = 0;
        long moving = 0;
        for (int i = 0; i < 600; i++) {
            long start = System.nanoTime();
            assertEquals(0, scan(states).remaining());
            still += i < 500 ? 0 : System.nanoTime() - start;
            for (FakeEntity pig : reader.entities) {
                pig.move[0] += 0.01;
                pig.move[3] = 0.01;
            }
            start = System.nanoTime();
            scan(states);
            moving += i < 500 ? 0 : System.nanoTime() - start;
            assertEquals(2000, masks(out).size());
            for (FakeEntity pig : reader.entities) {
                pig.move[3] = 0;
            }
            scan(states);
        }
        System.out.printf("[entity scan] 2000 entities: the first scan %.2f ms, a still scan %.1f us, a scan where all move %.1f us%n",
                whole / 1e6, still / 100 / 1e3, moving / 100 / 1e3);
        var threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads instanceof com.sun.management.ThreadMXBean, "this JVM counts no allocations");
        var counter = (com.sun.management.ThreadMXBean) threads;
        assumeTrue(counter.isThreadAllocatedMemorySupported(), "this JVM counts no allocations");
        long before = counter.getCurrentThreadAllocatedBytes();
        scan(states);
        long allocated = counter.getCurrentThreadAllocatedBytes() - before;
        assertTrue(allocated < 2000, "a still scan of 2000 entities allocated " + allocated + " bytes");
    }

    private ByteBuffer scan(EntityStates states) {
        reader.at = -1;
        out = states.scan(reader, cells, out.clear());
        return out.flip();
    }

    private static FakeEntity entity(int id, int kind) {
        FakeEntity entity = new FakeEntity();
        entity.values[EntityStates.TARGET_ID] = -1;
        entity.id = id;
        entity.kind = kind;
        entity.uuidLeast = id;
        return entity;
    }

    /**
     * An entry's groups, its MOVE, its NAME's shown name, STATE's flags, SPAWN's body class, EQUIPMENT's slots in order and
     * INVENTORY's slot numbers; null or 0 for a group it lacks.
     */
    private record Entry(int id, int mask, float[] move, String name, int flags, int body, List<Integer> slots,
            List<Integer> inventory) {
    }

    private void regions(int... boxes) throws ProtocolException {
        ByteBuffer payload = ByteBuffer.allocate(4 + boxes.length * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt(boxes.length / GameMessages.REGION_INTS);
        for (int value : boxes) {
            payload.putInt(value);
        }
        BlockCells.Regions latest = new BlockCells.Regions();
        latest.add(payload.flip());
        cells.take(latest);
    }

    private static List<List<Integer>> masks(ByteBuffer messages) {
        return entries(messages).stream().map(entry -> List.of(entry.id(), entry.mask())).toList();
    }

    private static List<float[]> moves(ByteBuffer messages) {
        return entries(messages).stream().map(Entry::move).toList();
    }

    /** Reads every entry of the ENTITIES messages in {@code messages}, leaving it as it was. */
    private static List<Entry> entries(ByteBuffer messages) {
        ByteBuffer in = messages.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        List<Entry> entries = new ArrayList<>();
        while (in.hasRemaining()) {
            int end = in.position() + Messages.LENGTH_BYTES + in.getInt();
            assertEquals(GameMessages.ENTITIES, in.get());
            int count = in.getInt();
            for (int i = 0; i < count; i++) {
                int id = in.getInt();
                int mask = in.getInt();
                float[] move = null;
                String name = null;
                int flags = 0;
                int body = 0;
                List<Integer> slots = new ArrayList<>();
                List<Integer> inventory = new ArrayList<>();
                if ((mask & GameMessages.SPAWN) != 0) {
                    body = in.get(in.position() + 17);
                }
                skip(in, mask, GameMessages.SPAWN, 22);
                if ((mask & GameMessages.MOVE) != 0) {
                    move = new float[9];
                    in.asFloatBuffer().get(move);
                    in.position(in.position() + 36);
                }
                if ((mask & GameMessages.STATE) != 0) {
                    flags = Short.toUnsignedInt(in.getShort(in.position()));
                    in.position(in.position() + 18);
                }
                if ((mask & GameMessages.LINKS) != 0) {
                    in.position(in.position() + 8);
                    in.position(in.position() + 1 + 4 * Byte.toUnsignedInt(in.get(in.position())));
                }
                if ((mask & GameMessages.NAME) != 0) {
                    name = text(in);
                    in.get();
                    text(in);
                }
                skip(in, mask, GameMessages.LIVING, 17);
                if ((mask & GameMessages.EQUIPMENT) != 0) {
                    int bits = in.get();
                    for (int slot = 0; slot < GameMessages.EQUIPMENT_SLOTS; slot++) {
                        if ((bits & 1 << slot) != 0) {
                            slots.add(slot);
                            skipItem(in);
                        }
                    }
                }
                if ((mask & GameMessages.ATTRIBUTES) != 0) {
                    int attributes = Short.toUnsignedInt(in.getShort());
                    in.position(in.position() + 12 * attributes);
                }
                if ((mask & GameMessages.PLAYER) != 0) {
                    text(in);
                    in.position(in.position() + 22);
                }
                if ((mask & GameMessages.INVENTORY) != 0) {
                    int slotCount = Byte.toUnsignedInt(in.get());
                    for (int slot = 0; slot < slotCount; slot++) {
                        inventory.add(Byte.toUnsignedInt(in.get()));
                        skipItem(in);
                    }
                }
                if ((mask & GameMessages.STACK) != 0) {
                    skipItem(in);
                }
                if ((mask & GameMessages.EFFECTS) != 0) {
                    int effects = Short.toUnsignedInt(in.getShort());
                    in.position(in.position() + 9 * effects);
                }
                skip(in, mask, GameMessages.TARGET, 4);
                entries.add(new Entry(id, mask, move, name, flags, body, slots, inventory));
            }
            assertEquals(end, in.position());
        }
        return entries;
    }

    private static void skipItem(ByteBuffer in) {
        if (in.get() != 0) {
            in.position(in.position() + 8);
            text(in);
            in.position(in.position() + 8);
            in.position(in.position() + 1 + 8 * Byte.toUnsignedInt(in.get(in.position())));
            in.position(in.position() + 1 + 20 * Byte.toUnsignedInt(in.get(in.position())));
        }
    }

    private static void skip(ByteBuffer in, int mask, int group, int bytes) {
        if ((mask & group) != 0) {
            in.position(in.position() + bytes);
        }
    }

    /** A text, which must be valid UTF-8 and no longer than a name may be. */
    private static String text(ByteBuffer in) {
        byte[] utf8 = new byte[Short.toUnsignedInt(in.getShort())];
        in.get(utf8);
        assertTrue(utf8.length <= GameMessages.MAX_NAME_BYTES, "a text of " + utf8.length + " bytes");
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException e) {
            throw new AssertionError("a text that is not UTF-8", e);
        }
    }

    /** The game's MAX_INCOMING_MESSAGE_BYTES, read from game_connection.gd so the test follows it. */
    private static int gameIncomingCap() throws IOException {
        Matcher cap = Pattern.compile("const MAX_INCOMING_MESSAGE_BYTES := 1 << (\\d+)")
                .matcher(Files.readString(Path.of("bridge", "addons", "gdinmc_bridge", "game", "game_connection.gd")));
        assertTrue(cap.find());
        return 1 << Integer.parseInt(cap.group(1));
    }

    private static byte[] example(String name) throws IOException {
        for (String line : Files.readAllLines(Path.of("bridge", "test", "game_protocol_examples.txt"))) {
            String[] parts = line.split("=");
            if (parts.length == 2 && parts[0].strip().equals(name)) {
                return HexFormat.of().parseHex(parts[1].strip());
            }
        }
        throw new IOException("No example " + name);
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.duplicate().get(bytes);
        return bytes;
    }

    private static final class FakeEntity {
        int id;
        int kind;
        long uuidMost;
        long uuidLeast;
        int type;
        int body;
        double[] move = new double[9];
        int[] values = new int[EntityStates.VALUES];
        int[] passengers = new int[0];
        /** Effects from the server as the reader writes them, or null while the server has sent none. */
        int[] effects;
        Object name = "Pig";
        Object customName;
        String playerName = "Alex";
        FakeStack[] equipment = emptySlots(GameMessages.EQUIPMENT_SLOTS);
        /** The Owner's inventory, or null for an entity whose inventory the client does not know. */
        FakeStack[] inventory;
        FakeStack stack = EMPTY;
        int[] attributeIds = new int[0];
        double[] attributeValues = new double[0];
    }

    private static final FakeStack EMPTY = new FakeStack(0, 0, 0);

    private static FakeStack[] emptySlots(int count) {
        FakeStack[] slots = new FakeStack[count];
        Arrays.fill(slots, EMPTY);
        return slots;
    }

    /** A stack, compared by its object as Minecraft's are, which can change in place. Id 9 is the example's sword. */
    private static final class FakeStack {
        final int id;
        int count;
        int damage;
        /** The item it gives, when a test sets it, else one made from the id. */
        ItemValue item;

        FakeStack(int id, int count, int damage) {
            this.id = id;
            this.count = count;
            this.damage = damage;
        }

        FakeStack(ItemValue item) {
            this(item.id(), item.count(), item.damage());
            this.item = item;
        }

        boolean sameItems(FakeStack other) {
            return id == other.id && count == other.count && damage == other.damage;
        }

        ItemValue value() {
            if (item != null) {
                return item;
            }
            if (id == 0) {
                return null;
            }
            return id == 9 ? ItemValueTest.sword() : new ItemValue(id, count, new byte[0], damage, 0, List.of(), List.of());
        }
    }

    /** Reads its list, and builds nothing, so a scan's allocations are the scan's own. Counts the items it was asked for. */
    private static final class FakeReader implements EntityStates.Reader {
        final List<FakeEntity> entities = new ArrayList<>();
        int at = -1;
        int items;
        int sameItems;

        private FakeEntity entity() {
            return entities.get(at);
        }

        @Override
        public boolean next() {
            return ++at < entities.size();
        }

        @Override
        public int id() {
            return entity().id;
        }

        @Override
        public long uuidMost() {
            return entity().uuidMost;
        }

        @Override
        public long uuidLeast() {
            return entity().uuidLeast;
        }

        @Override
        public int kind() {
            return entity().kind;
        }

        @Override
        public int type() {
            return entity().type;
        }

        @Override
        public int body() {
            return entity().body;
        }

        @Override
        public int read(double[] move, int[] values, int[] passengers) {
            FakeEntity entity = entity();
            System.arraycopy(entity.move, 0, move, 0, move.length);
            System.arraycopy(entity.values, 0, values, 0, values.length);
            System.arraycopy(entity.passengers, 0, passengers, 0, entity.passengers.length);
            return entity.passengers.length;
        }

        @Override
        public Object name() {
            return entity().name;
        }

        @Override
        public Object customName() {
            return entity().customName;
        }

        @Override
        public String text(Object name) {
            return (String) name;
        }

        @Override
        public String playerName() {
            return entity().playerName;
        }

        @Override
        public int items(Object[] stacks, int[] counts, int[] damages) {
            FakeEntity entity = entity();
            if (entity.kind == GameMessages.KIND_ITEM) {
                put(stacks, counts, damages, EntityStates.STACK_SLOT, entity.stack);
                return GameMessages.STACK;
            }
            for (int slot = 0; slot < GameMessages.EQUIPMENT_SLOTS; slot++) {
                put(stacks, counts, damages, slot, entity.equipment[slot]);
            }
            if (entity.inventory == null) {
                return GameMessages.EQUIPMENT;
            }
            for (int slot = 0; slot < GameMessages.INVENTORY_SLOTS; slot++) {
                put(stacks, counts, damages, EntityStates.INVENTORY_SLOT + slot, entity.inventory[slot]);
            }
            return GameMessages.EQUIPMENT | GameMessages.INVENTORY;
        }

        private static void put(Object[] stacks, int[] counts, int[] damages, int slot, FakeStack stack) {
            stacks[slot] = stack;
            counts[slot] = stack.count;
            damages[slot] = stack.damage;
        }

        @Override
        public boolean sameItem(Object sent, Object now) {
            sameItems++;
            return ((FakeStack) sent).sameItems((FakeStack) now);
        }

        @Override
        public ItemValue item(Object stack) {
            items++;
            return ((FakeStack) stack).value();
        }

        @Override
        public int attributes(int[] ids, double[] values) {
            FakeEntity entity = entity();
            System.arraycopy(entity.attributeIds, 0, ids, 0, entity.attributeIds.length);
            System.arraycopy(entity.attributeValues, 0, values, 0, entity.attributeValues.length);
            return entity.attributeIds.length;
        }

        @Override
        public int effects(int[] effects) {
            FakeEntity entity = entity();
            if (entity.effects == null) {
                return -1;
            }
            System.arraycopy(entity.effects, 0, effects, 0, entity.effects.length);
            return entity.effects.length / 3;
        }
    }
}
