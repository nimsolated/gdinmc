package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import io.github.nimsolated.gdinmc.game.GameMessages.ViewHello;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.writing.Actions;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The mod encodes and decodes exactly the bytes in game_protocol_examples.txt, which the Bridge's tests read too. */
class GameMessagesTest {

    private static final Path EXAMPLES = Path.of("bridge", "test", "game_protocol_examples.txt");
    private static final Map<String, byte[]> examples = new HashMap<>();

    @BeforeAll
    static void readExamples() throws IOException {
        for (String line : Files.readAllLines(EXAMPLES)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("=");
            examples.put(parts[0].strip(), HexFormat.of().parseHex(parts[1].strip()));
        }
    }

    @Test
    void helloMatchesTheExample() throws ProtocolException {
        assertArrayEquals(examples.get("hello"), bytes(GameMessages.encodeHello(new Hello(GameMessages.GAME_PROTOCOL_VERSION, "abc123"))));
        assertEquals(new Hello(GameMessages.GAME_PROTOCOL_VERSION, "abc123"), GameMessages.decodeHello(payload("hello")));
    }

    @Test
    void welcomeMatchesTheExample() {
        assertArrayEquals(examples.get("welcome"), bytes(GameMessages.encodeWelcome(3)));
    }

    @Test
    void viewHelloMatchesTheExample() throws ProtocolException {
        ViewHello hello = new ViewHello("abc123", 3, 0x000a0b2cL, 4242);
        assertArrayEquals(examples.get("view_hello"), bytes(GameMessages.encodeViewHello(hello)));
        assertEquals(hello, GameMessages.decodeViewHello(payload("view_hello")));
    }

    @Test
    void aViewHelloWhoseTokenLengthIsWrongIsRefused() {
        ByteBuffer payload = payload("view_hello");
        assertThrows(ProtocolException.class, () -> GameMessages.decodeViewHello(payload.limit(payload.limit() - 1)));
    }

    @Test
    void aHelloWhoseTokenLengthIsWrongIsRefused() {
        ByteBuffer payload = payload("hello");
        assertThrows(ProtocolException.class, () -> GameMessages.decodeHello(payload.limit(payload.limit() - 1)));
    }

    @Test
    void freeMatchesTheExample() throws ProtocolException {
        assertEquals(new Free(GameMessages.FREE_OBJECT, 7), decode("free"));
    }

    @Test
    void aFreeOfAMeshTextureOrMaterialIsRefused() {
        for (int kind = 1; kind < GameMessages.FREE_OBJECT; kind++) {
            ByteBuffer free = copy("free");
            free.put(0, (byte) kind);
            assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.FREE, free));
        }
    }

    @Test
    void transformsMatchTheExampleFromTheGivenEntry() throws ProtocolException {
        ByteBuffer payload = payload("transforms");
        int count = GameMessages.transformCount(payload);
        assertEquals(2, count);
        int[] ids = new int[3];
        float[] values = new float[3 * GameMessages.TRANSFORM_FLOATS];
        GameMessages.decodeTransforms(payload, count, ids, values, 1);
        assertArrayEquals(new int[] {0, 7, 9}, ids);
        assertArrayEquals(new float[] {
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 2, -3,
            0, 0, -1, 0, 1, 0, 1, 0, 0, 0.5f, 0, 0}, values);
    }

    @Test
    void blockRegionsMatchTheExample() throws ProtocolException {
        ByteBuffer payload = payload("block_regions");
        int count = GameMessages.regionCount(payload);
        assertEquals(2, count);
        int[] regions = new int[count * GameMessages.REGION_INTS];
        GameMessages.decodeRegions(payload, count, regions);
        assertArrayEquals(new int[] {-1, -3, -5, 3, 2, 0, 7, 0, 0, 0, 1, 1, 1, 0xfffffffe}, regions);
        ByteBuffer wrong = copy("block_regions");
        wrong.putInt(0, 3);
        assertThrows(ProtocolException.class, () -> GameMessages.regionCount(wrong));
    }

    @Test
    void blockShapesMatchTheExampleAndStartAtTheGivenId() {
        double[] stair = {0, 0, 0, 1, 0.5, 1, 0, 0.5, 0.5, 1, 1, 1};
        List<double[]> shapes = List.of(new double[] {0, 0, 0, 1, 1, 1}, stair);
        assertArrayEquals(examples.get("block_shapes"), bytes(GameMessages.encodeBlockShapes(shapes, 0)));
        ByteBuffer onlyTheStair = GameMessages.encodeBlockShapes(shapes, 1);
        assertEquals(1, onlyTheStair.getInt(Messages.HEADER_BYTES), "shape count");
        assertEquals(1, onlyTheStair.getInt(Messages.HEADER_BYTES + 4), "the stair's id");
    }

    @Test
    void blockCellsMatchTheExampleAndReuseABigEnoughBuffer() {
        int[] cells = {1, -1, -3, 0, -2, 5, 7, GameMessages.NO_BLOCK, 99, 99, 99, 99};
        ByteBuffer first = GameMessages.encodeBlockCells(ByteBuffer.allocate(0), cells, 2);
        assertArrayEquals(examples.get("block_cells"), bytes(first.duplicate()));
        ByteBuffer big = ByteBuffer.allocate(256);
        ByteBuffer reused = GameMessages.encodeBlockCells(big, cells, 2);
        assertSame(big, reused);
        assertArrayEquals(examples.get("block_cells"), bytes(reused));
    }

    @Test
    void ownerMatchesTheExample() {
        double[] box = {0.2, 0, 0.2, 0.8, 1.8, 0.8};
        double[] lead = {0.5, 0.9, 0.5};
        assertArrayEquals(examples.get("owner"), bytes(GameMessages.encodeOwner(ByteBuffer.allocate(0), true, box, lead)));
    }

    @Test
    void bodyMatchesTheExample() throws ProtocolException {
        Body body = (Body) decode("body");
        assertEquals(4, body.id());
        assertEquals(0x80000001, body.mask());
        assertEquals(GameMessages.MOVING_RIGID_BODY, body.flags());
        assertEquals(2, body.shapes().length);
        assertEquals(GameMessages.SHAPE_BOX, body.shapes()[0].type());
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0.5f, 0}, body.shapes()[0].transform());
        assertArrayEquals(new float[] {1, 2, 3}, body.shapes()[0].values());
        assertEquals(GameMessages.SHAPE_SPHERE, body.shapes()[1].type());
        assertArrayEquals(new float[] {0.5f}, body.shapes()[1].values());
    }

    @Test
    void aShapeWithTheWrongValueCountOrAnUnknownTypeIsRefused() {
        // The first shape's type, after id, mask, flags and count: the box's 3 values do not make a sphere.
        ByteBuffer sphere = copy("body");
        sphere.put(13, (byte) GameMessages.SHAPE_SPHERE);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.BODY, sphere));
        ByteBuffer unknown = copy("body");
        unknown.put(13, (byte) 8);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.BODY, unknown));
    }

    @Test
    void anIdAtTheLimitIsRefusedAndOneBelowIsRead() throws ProtocolException {
        ByteBuffer below = copy("body");
        below.putInt(0, GameMessages.MAX_ID - 1);
        assertEquals(GameMessages.MAX_ID - 1, ((Body) GameMessages.decode(GameMessages.BODY, below)).id());
        ByteBuffer at = copy("body");
        at.putInt(0, GameMessages.MAX_ID);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.BODY, at));
    }

    @Test
    void aCountPastTheRemainingBytesIsRefused() {
        ByteBuffer body = copy("body");
        // The shape count, after the id, the mask and the flags. Would allocate a billion shapes if it were believed.
        body.putInt(9, 1 << 30);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.BODY, body));
        ByteBuffer transforms = copy("transforms");
        transforms.putInt(0, 3);
        assertThrows(ProtocolException.class, () -> GameMessages.transformCount(transforms));
    }

    @Test
    void queryMatchesTheExampleFromTheGivenInt() throws ProtocolException {
        int[] query = new int[1 + GameMessages.QUERY_INTS];
        GameMessages.decodeQuery(payload("query"), query, 1);
        assertArrayEquals(new int[] {0, 7, GameMessages.QUERY_BLOCK, Float.floatToIntBits(1.5f), Float.floatToIntBits(-2),
            Float.floatToIntBits(0.25f)}, query);
    }

    @Test
    void aSavedDataQueryMatchesTheExampleWithItsEntityId() throws ProtocolException {
        int[] query = new int[GameMessages.QUERY_INTS];
        GameMessages.decodeQuery(payload("query_saved_data"), query, 0);
        assertArrayEquals(new int[] {11, GameMessages.QUERY_SAVED_DATA, 42, 0, 0}, query);
    }

    @Test
    void aQueryOfAnotherKindOrSizeIsRefused() {
        ByteBuffer unknown = copy("query");
        unknown.put(4, (byte) 5);
        assertThrows(ProtocolException.class, () -> GameMessages.decodeQuery(unknown, new int[GameMessages.QUERY_INTS], 0));
        ByteBuffer savedDataOfAPointsSize = copy("query");
        savedDataOfAPointsSize.put(4, (byte) GameMessages.QUERY_SAVED_DATA);
        assertThrows(ProtocolException.class, () -> GameMessages.decodeQuery(savedDataOfAPointsSize, new int[GameMessages.QUERY_INTS],
                0));
        for (String name : List.of("query", "query_saved_data")) {
            ByteBuffer shorter = copy(name);
            assertThrows(ProtocolException.class, () -> GameMessages.decodeQuery(shorter.limit(shorter.limit() - 1),
                    new int[GameMessages.QUERY_INTS], 0));
        }
    }

    @Test
    void stringsMatchTheExampleFromTheGivenIndex() {
        List<String> texts = List.of("", "minecraft:oak_stairs", "facing", "east", "minecraft:overworld", "minecraft:plains");
        assertArrayEquals(examples.get("strings"), bytes(GameMessages.encodeStrings(texts, 1)));
    }

    @Test
    void worldMatchesTheExampleAndReusesABigEnoughBuffer() {
        ByteBuffer big = ByteBuffer.allocate(64);
        ByteBuffer world = GameMessages.encodeWorld(big, 1234, 0, 6000, 3, 0.5f, 0.25f, 4, 0.75f, 0.5f);
        assertSame(big, world);
        assertArrayEquals(examples.get("world"), bytes(world));
    }

    @Test
    void placementMatchesTheExample() {
        Placement placement = new Placement(10.25, -58.375, -4.5, 180f);
        assertArrayEquals(examples.get("placement"),
                bytes(GameMessages.encodePlacement(placement.corner(), placement.cellOrigin(), placement.turns())));
    }

    @Test
    void casterCubesMatchTheExampleUnderItsPlacement() {
        Placement placement = new Placement(10.25, -58.375, -4.5, 180f);
        int[] cubes = {11, -60, -7, 8, -59, -5, 99, 99, 99};
        assertArrayEquals(examples.get("caster_cubes"),
                bytes(GameMessages.encodeCasterCubes(ByteBuffer.allocate(0), cubes, 2, placement)));
    }

    @Test
    void castersMatchTheExampleAndOnlyZeroOrOneIsRead() throws ProtocolException {
        assertTrue(GameMessages.decodeCasters(payload("casters")));
        assertThrows(ProtocolException.class, () -> GameMessages.decodeCasters(ByteBuffer.wrap(new byte[] {2})));
        assertThrows(ProtocolException.class, () -> GameMessages.decodeCasters(ByteBuffer.wrap(new byte[] {1, 0})));
    }

    @Test
    void answersMatchTheExamplesOneAfterAnotherInAGrowingBuffer() {
        ByteBuffer answers = ByteBuffer.allocate(4);
        answers = GameMessages.appendAnswer(answers, 7, GameMessages.QUERY_BLOCK, new int[] {1, 2, 3}, 3);
        answers = GameMessages.appendAnswer(answers, 8, GameMessages.QUERY_BIOME, new int[] {5}, 1);
        answers = GameMessages.appendAnswer(answers, 9, GameMessages.QUERY_LIGHT, new int[] {3, 15}, 2);
        answers = GameMessages.appendAnswer(answers, 10, GameMessages.QUERY_BLOCK, new int[0], 0);
        ByteBuffer expected = ByteBuffer.allocate(64);
        for (String name : List.of("answer_block", "answer_biome", "answer_light", "answer_not_found")) {
            expected.put(examples.get(name));
        }
        assertArrayEquals(bytes(expected.flip()), bytes(answers.flip()));
    }

    @Test
    void theActionsExampleWalksAsTwoActionsAndTheResultsMatchTheirExamples() throws ProtocolException {
        ByteBuffer actions = payload("actions");
        assertEquals(2, Actions.check(actions));
        int at = actions.position();
        assertEquals(List.of(7, Actions.SET_TIME, 8, 42000L), List.of(Actions.request(actions, at), Actions.op(actions, at),
                Actions.payloadBytes(actions, at), actions.getLong(at + Actions.ACTION_HEADER_BYTES)));
        at = Actions.next(actions, at);
        assertEquals(List.of(8, Actions.SET_WEATHER, 5, (byte) Actions.THUNDER, 600), List.of(Actions.request(actions, at),
                Actions.op(actions, at), Actions.payloadBytes(actions, at), actions.get(at + Actions.ACTION_HEADER_BYTES),
                actions.getInt(at + Actions.ACTION_HEADER_BYTES + 1)));
        ByteBuffer results = GameMessages.appendActionResult(ByteBuffer.allocate(4), 7, Actions.OK, ByteBuffer.allocate(0), 0);
        results = GameMessages.appendActionResult(results, 9, Actions.INVALID, ByteBuffer.wrap("xbad".getBytes()).position(1), 3);
        ByteBuffer expected = ByteBuffer.allocate(64).put(examples.get("action_result_ok")).put(examples.get("action_result_invalid"));
        assertArrayEquals(bytes(expected.flip()), bytes(results.flip()));
    }

    /** The command's text is the whole payload, and the server's result body is the example's, as the client passes it on. */
    @Test
    void theCommandExampleFitsAndTheServersCommandResultIsItsExample() throws ProtocolException {
        ByteBuffer actions = payload("command_action");
        assertEquals(1, Actions.check(actions));
        int at = actions.position();
        int bytes = Actions.payloadBytes(actions, at);
        assertEquals(List.of(1, Actions.COMMAND, true), List.of(Actions.request(actions, at), Actions.op(actions, at),
                Actions.fits(Actions.COMMAND, bytes)));
        assertEquals("time set 1000", StandardCharsets.UTF_8.decode(actions.slice(at + Actions.ACTION_HEADER_BYTES, bytes)).toString());
        ByteBuffer results = Actions.appendCommandResult(Actions.startResults(ByteBuffer.allocate(8)), 1, true, 1000,
                "Set the time to 1000", Actions.MAX_DETAIL_BYTES);
        assertArrayEquals(bytes(payload("command_result")), bytes(results.flip()));
    }

    /** Each path op names its side, then its text, and a path's value reaches the game as the example's tree. */
    @Test
    void thePathExamplesFitTheirOpsAndAValueIsItsTree() throws ProtocolException {
        ByteBuffer actions = payload("path_actions");
        assertEquals(2, Actions.check(actions));
        List<List<Object>> seen = new ArrayList<>();
        for (int at = actions.position(); at < actions.limit(); at = Actions.next(actions, at)) {
            int bytes = Actions.payloadBytes(actions, at);
            seen.add(List.of(Actions.request(actions, at), Actions.op(actions, at), Actions.fits(Actions.op(actions, at), bytes),
                    (int) actions.get(at + Actions.ACTION_HEADER_BYTES),
                    StandardCharsets.UTF_8.decode(actions.slice(at + Actions.ACTION_HEADER_BYTES + 1, bytes - 1)).toString()));
        }
        assertEquals(List.of(List.of(1, Actions.PATH_GET, true, Actions.CLIENT_SIDE, "player.getHealth()"),
                List.of(2, Actions.PATH_SET, true, Actions.CLIENT_SIDE, "minecraft.options.hideGui = true")), seen);
        assertEquals(false, Actions.fits(Actions.PATH_GET, 1));
        ByteBuffer tree = ValueTree.appendObject(ByteBuffer.allocate(4), Arrays.asList(20.0f, true, null), type -> true,
                ValueTree.MAX_BYTES);
        ByteBuffer results = GameMessages.appendActionResult(ByteBuffer.allocate(8), 1, Actions.OK, tree.flip(), tree.remaining());
        assertArrayEquals(examples.get("path_value_result"), bytes(results.flip()));
    }

    @Test
    void theBlockAndEntityActionsExampleFitsEachOpAndHoldsItsValues() throws ProtocolException {
        ByteBuffer actions = payload("block_and_entity_actions");
        assertEquals(9, Actions.check(actions));
        List<List<Object>> seen = new ArrayList<>();
        int at = actions.position();
        for (int i = 0; i < 9; i++) {
            int op = Actions.op(actions, at);
            int bytes = Actions.payloadBytes(actions, at);
            assertTrue(Actions.fits(op, bytes), "op " + op + " with " + bytes + " bytes");
            ByteBuffer payload = actions.slice(at + Actions.ACTION_HEADER_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN);
            List<Object> values = new ArrayList<>(List.of(Actions.request(actions, at), op));
            switch (op) {
                case Actions.SET_BLOCK -> values.addAll(List.of(payload.getInt(0), payload.getInt(4), payload.getInt(8),
                        StandardCharsets.UTF_8.decode(payload.slice(12, bytes - 12)).toString()));
                case Actions.TELEPORT, Actions.VELOCITY -> values.addAll(List.of(payload.getInt(0), payload.getDouble(4),
                        payload.getDouble(12), payload.getDouble(20)));
                case Actions.LOOK -> values.addAll(List.of(payload.getInt(0), payload.getFloat(4), payload.getFloat(8)));
                case Actions.CUSTOM_NAME -> values.addAll(List.of(payload.getInt(0), payload.get(4),
                        StandardCharsets.UTF_8.decode(payload.slice(5, bytes - 5)).toString()));
                case Actions.FLAG -> values.addAll(List.of(payload.getInt(0), payload.get(4), payload.get(5)));
                case Actions.TICKS -> values.addAll(List.of(payload.getInt(0), payload.get(4), payload.getInt(5)));
                default -> values.addAll(List.of(payload.getInt(0), payload.getInt(4)));
            }
            seen.add(values);
            at = Actions.next(actions, at);
        }
        assertEquals(List.of(
                List.of(1, Actions.SET_BLOCK, 1, -60, 2, "minecraft:gold_block"),
                List.of(2, Actions.TELEPORT, 42, 0.5, -60.0, 2.5),
                List.of(3, Actions.LOOK, 42, 90f, -45f),
                List.of(4, Actions.VELOCITY, 42, 0.0, 0.5, 0.0),
                List.of(5, Actions.CUSTOM_NAME, 42, (byte) 1, "Pig"),
                List.of(6, Actions.FLAG, 42, (byte) Actions.GLOWING, (byte) 1),
                List.of(7, Actions.TICKS, 42, (byte) Actions.FIRE, 100),
                List.of(8, Actions.VEHICLE, 42, 7),
                List.of(9, Actions.LEASH, 42, -1)), seen);
    }

    /** Each action fits its op, and its text and values sit where WriteRelay reads them. */
    @Test
    void theLivingAndPlayerActionsExampleFitsEachOpAndHoldsItsValuesWhereTheRelayReadsThem() throws ProtocolException {
        ByteBuffer actions = payload("living_and_player_actions");
        assertEquals(17, Actions.check(actions));
        Map<Integer, Integer> textAt = Map.of(Actions.MERGE_DATA, 4, Actions.ATTRIBUTE_BASE, 12, Actions.ADD_EFFECT, 9,
                Actions.REMOVE_EFFECT, 4, Actions.EQUIPMENT, 9, Actions.INVENTORY_SLOT, 9, Actions.ITEM, 8);
        List<Integer> ops = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        Map<Integer, ByteBuffer> payloads = new HashMap<>();
        int at = actions.position();
        for (int i = 0; i < 17; i++) {
            int op = Actions.op(actions, at);
            int bytes = Actions.payloadBytes(actions, at);
            assertTrue(Actions.fits(op, bytes), "op " + op + " with " + bytes + " bytes");
            assertEquals(i + 1, Actions.request(actions, at));
            ByteBuffer payload = actions.slice(at + Actions.ACTION_HEADER_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN);
            ops.add(op);
            payloads.put(op, payload);
            if (textAt.containsKey(op)) {
                texts.add(StandardCharsets.UTF_8.decode(payload.slice(textAt.get(op), bytes - textAt.get(op))).toString());
            }
            at = Actions.next(actions, at);
        }
        assertEquals(List.of(Actions.MERGE_DATA, Actions.HEALTH, Actions.ABSORPTION, Actions.DAMAGE, Actions.ATTRIBUTE_BASE, Actions.ADD_EFFECT,
                Actions.REMOVE_EFFECT, Actions.TARGET, Actions.EQUIPMENT, Actions.BABY, Actions.ARROWS, Actions.GAME_MODE, Actions.FOOD,
                Actions.XP, Actions.SELECTED_SLOT, Actions.INVENTORY_SLOT, Actions.ITEM), ops);
        assertEquals(List.of("{NoAI:1b}", "minecraft:generic.max_health", "minecraft:night_vision", "minecraft:slowness",
                "minecraft:diamond_helmet", "minecraft:golden_apple", "minecraft:apple"), texts);
        assertEquals(List.of(42, 3f, 4f, 1.5f, 30.0, -1, (byte) 0, 7, (byte) Actions.HEAD, 1, (byte) 1, 2),
                List.of(payloads.get(Actions.MERGE_DATA).getInt(0), payloads.get(Actions.HEALTH).getFloat(4),
                        payloads.get(Actions.ABSORPTION).getFloat(4), payloads.get(Actions.DAMAGE).getFloat(4),
                        payloads.get(Actions.ATTRIBUTE_BASE).getDouble(4), payloads.get(Actions.ADD_EFFECT).getInt(4),
                        payloads.get(Actions.ADD_EFFECT).get(8), payloads.get(Actions.TARGET).getInt(4), payloads.get(Actions.EQUIPMENT).get(4),
                        payloads.get(Actions.EQUIPMENT).getInt(5), payloads.get(Actions.BABY).get(4), payloads.get(Actions.ARROWS).getInt(4)));
        assertEquals(List.of(7, (byte) 1, (byte) Actions.HUNGER, 7f, (byte) Actions.XP_PROGRESS, 0.5f, (byte) 3, (byte) 8, 5, 9, 3),
                List.of(payloads.get(Actions.GAME_MODE).getInt(0), payloads.get(Actions.GAME_MODE).get(4), payloads.get(Actions.FOOD).get(4),
                        payloads.get(Actions.FOOD).getFloat(5), payloads.get(Actions.XP).get(4), payloads.get(Actions.XP).getFloat(5),
                        payloads.get(Actions.SELECTED_SLOT).get(4), payloads.get(Actions.INVENTORY_SLOT).get(4),
                        payloads.get(Actions.INVENTORY_SLOT).getInt(5), payloads.get(Actions.ITEM).getInt(0), payloads.get(Actions.ITEM).getInt(4)));
    }

    /** NBT of every type, written as CompoundTag.write writes it, makes the example's value tree. */
    @Test
    void savedDataMatchesTheExample() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream nbt = new DataOutputStream(bytes);
        named(nbt, 1, "OnGround").writeByte(1);
        named(nbt, 2, "Fire").writeShort(-1);
        named(nbt, 3, "Air").writeInt(300);
        named(nbt, 4, "Time").writeLong(1L << 40);
        named(nbt, 5, "Health").writeFloat(5);
        named(nbt, 9, "Pos").writeByte(6);
        nbt.writeInt(2);
        nbt.writeDouble(1.5);
        nbt.writeDouble(-2);
        named(nbt, 7, "Data").writeInt(2);
        nbt.write(new byte[] {1, 2});
        named(nbt, 8, "Name").writeUTF("Pig");
        named(nbt, 10, "Brain");
        named(nbt, 10, "memories").writeByte(0);
        nbt.writeByte(0);
        named(nbt, 11, "UUID").writeInt(4);
        for (int part = 1; part <= 4; part++) {
            nbt.writeInt(part);
        }
        named(nbt, 12, "Seeds").writeInt(1);
        nbt.writeLong(-1);
        nbt.writeByte(0);
        assertArrayEquals(examples.get("answer_saved_data"),
                bytes(GameMessages.appendSavedData(ByteBuffer.allocate(4), 11, bytes.toByteArray()).flip()));
    }

    @Test
    void anUnknownOrRetiredTypeAndASecondHelloAreRefused() {
        assertThrows(ProtocolException.class, () -> GameMessages.decode((byte) 99, copy("free")));
        // MESH, which the mod read before Godot drew the game.
        assertThrows(ProtocolException.class, () -> GameMessages.decode((byte) 2, copy("free")));
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.HELLO, payload("hello")));
    }

    private static DataOutputStream named(DataOutputStream nbt, int type, String name) throws IOException {
        nbt.writeByte(type);
        nbt.writeUTF(name);
        return nbt;
    }

    private static GameMessages.Message decode(String name) throws ProtocolException {
        return GameMessages.decode(examples.get(name)[Messages.LENGTH_BYTES], payload(name));
    }

    private static ByteBuffer payload(String name) {
        byte[] message = examples.get(name);
        return ByteBuffer.wrap(message, Messages.HEADER_BYTES, message.length - Messages.HEADER_BYTES).slice();
    }

    /** A payload the test may change without changing the example. */
    private static ByteBuffer copy(String name) {
        return ByteBuffer.wrap(bytes(payload(name))).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
