package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import io.github.nimsolated.gdinmc.game.GameMessages.ViewHello;
import io.github.nimsolated.gdinmc.game.GameMessages.Instances;
import io.github.nimsolated.gdinmc.game.GameMessages.Material;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Sprite;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.game.GameMessages.Texture;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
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
    /** Where the mesh example's third index sits in its payload: after the 17 header bytes and 36 + 36 + 24 + 12 of vertices. */
    private static final int MESH_THIRD_INDEX = 17 + 36 + 36 + 24 + 12 + 8;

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
        assertArrayEquals(examples.get("hello"), bytes(GameMessages.encodeHello(new Hello(6, "abc123"))));
        assertEquals(new Hello(6, "abc123"), GameMessages.decodeHello(payload("hello")));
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
    void meshMatchesTheExample() throws ProtocolException {
        Mesh mesh = (Mesh) decode("mesh");
        assertEquals(2, mesh.id());
        assertEquals(2, mesh.surfaces().length);
        Surface triangle = mesh.surfaces()[0];
        assertArrayEquals(new float[] {0, 0, 0, 1, 0, 0, 0, 1, 0}, triangle.positions());
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1, 0, 0, 1}, triangle.normals());
        assertArrayEquals(new float[] {0, 0, 1, 0, 0, 1}, triangle.uvs());
        assertArrayEquals(HexFormat.of().parseHex("ff0000ff00ff00ff0000ff80"), triangle.colours());
        assertArrayEquals(new int[] {0, 1, 2}, triangle.indices());
        Surface empty = mesh.surfaces()[1];
        assertEquals(0, empty.vertexCount());
        assertEquals(0, empty.indices().length);
        assertNull(empty.colours());
    }

    @Test
    void textureMatchesTheExample() throws ProtocolException {
        Texture texture = (Texture) decode("texture");
        assertEquals(1, texture.id());
        assertEquals(2, texture.width());
        assertEquals(1, texture.height());
        assertArrayEquals(HexFormat.of().parseHex("ff00008000ff00ff"), texture.rgba());
    }

    @Test
    void materialMatchesTheExample() throws ProtocolException {
        Material material = (Material) decode("material");
        assertEquals(3, material.id());
        assertArrayEquals(new float[] {1, 0.5f, 0.25f, 1}, material.albedo());
        assertEquals(1, material.texture());
        assertEquals(GameMessages.CUTOUT, material.transparency());
        assertEquals(0.5f, material.alphaThreshold());
        assertEquals(GameMessages.CULL_NONE, material.cull());
        assertEquals(GameMessages.NEAREST | GameMessages.VERTEX_COLOUR, material.flags());
        assertArrayEquals(new float[] {2, 2, 0.5f, 0}, material.uv());
    }

    @Test
    void objectMatchesTheExample() throws ProtocolException {
        GameObject object = (GameObject) decode("object");
        assertEquals(7, object.id());
        assertEquals(2, object.mesh());
        assertEquals(true, object.visible());
        assertArrayEquals(new int[] {3, -1}, object.materials());
    }

    @Test
    void spriteMatchesTheExample() throws ProtocolException {
        Sprite sprite = (Sprite) decode("sprite");
        assertEquals(4, sprite.id());
        assertEquals(1, sprite.texture());
        assertEquals(2, sprite.axis());
        assertArrayEquals(new float[] {-0.5f, -0.25f, 1, 0.5f}, sprite.rect());
        assertArrayEquals(new float[] {-0.5f, 1, 1, 0}, sprite.uv());
        assertEquals(GameMessages.BILLBOARD_ENABLED, sprite.billboard());
    }

    @Test
    void instancesMatchTheExampleWithTheirRowsTurnedToColumns() throws ProtocolException {
        Instances instances = (Instances) decode("instances");
        assertEquals(5, instances.id());
        assertEquals(2, instances.count());
        assertArrayEquals(new float[] {
            1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 2, 3,
            0, 0, -1, 0, 1, 0, 1, 0, 0, 0, 0, -1}, instances.transforms());
        assertArrayEquals(new float[] {1, 0, 0, 1, 1, 1, 1, 0.5f}, instances.colours());
    }

    @Test
    void instancesSkipCustomData() throws ProtocolException {
        // One unturned instance at (1, 2, 3), then 4 floats of custom data.
        ByteBuffer payload = ByteBuffer.allocate(9 + 16 * 4).order(ByteOrder.LITTLE_ENDIAN).putInt(5).putInt(1)
                .put((byte) GameMessages.INSTANCE_CUSTOM_DATA);
        for (float value : new float[] {1, 0, 0, 1, 0, 1, 0, 2, 0, 0, 1, 3, 9, 9, 9, 9}) {
            payload.putFloat(value);
        }
        Instances instances = (Instances) GameMessages.decode(GameMessages.INSTANCES, payload.flip());
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 1, 2, 3}, instances.transforms());
        assertNull(instances.colours());
    }

    @Test
    void aSpriteOffItsThreeAxesOrBillboardModesAndInstancesShortOfTheirCountAreRefused() {
        ByteBuffer sprite = copy("sprite");
        sprite.put(8, (byte) 3);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.SPRITE, sprite));
        ByteBuffer billboard = copy("sprite");
        billboard.put(billboard.limit() - 1, (byte) 3);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.SPRITE, billboard));
        ByteBuffer instances = copy("instances");
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.INSTANCES, instances.limit(instances.limit() - 4)));
    }

    @Test
    void freeMatchesTheExample() throws ProtocolException {
        assertEquals(new Free(GameMessages.FREE_OBJECT, 7), decode("free"));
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
    void pointsMatchTheExampleAndACountOffItsBytesIsRefused() throws ProtocolException {
        ByteBuffer payload = payload("points");
        assertEquals(3, GameMessages.pointsObject(payload));
        int count = GameMessages.pointCount(payload);
        assertEquals(2, count);
        float[] xyz = new float[count * 3];
        GameMessages.decodePoints(payload, count, xyz);
        assertArrayEquals(new float[] {1, 2, -3, 0.5f, 0, 0}, xyz);
        ByteBuffer wrong = copy("points");
        wrong.putInt(4, 3);
        GameMessages.pointsObject(wrong);
        assertThrows(ProtocolException.class, () -> GameMessages.pointCount(wrong));
    }

    @Test
    void blockRegionsMatchTheExample() throws ProtocolException {
        ByteBuffer payload = payload("block_regions");
        int count = GameMessages.regionCount(payload);
        assertEquals(2, count);
        int[] regions = new int[count * GameMessages.REGION_INTS];
        GameMessages.decodeRegions(payload, count, regions);
        assertArrayEquals(new int[] {-1, -3, -5, 3, 2, 0, 0, 0, 0, 1, 1, 1}, regions);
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
    void aMeshWithAnIndexPastItsVerticesIsRefused() {
        ByteBuffer payload = copy("mesh");
        payload.putInt(MESH_THIRD_INDEX, 3);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.MESH, payload));
    }

    @Test
    void aTextureOfTheWrongSizeIsRefused() {
        ByteBuffer payload = copy("texture");
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.TEXTURE, payload.limit(payload.limit() - 1)));
    }

    @Test
    void anIdAtTheLimitIsRefusedAndOneBelowIsRead() throws ProtocolException {
        ByteBuffer below = copy("object");
        below.putInt(0, GameMessages.MAX_ID - 1);
        assertEquals(GameMessages.MAX_ID - 1, ((GameObject) GameMessages.decode(GameMessages.OBJECT, below)).id());
        ByteBuffer at = copy("object");
        at.putInt(0, GameMessages.MAX_ID);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.OBJECT, at));
    }

    @Test
    void aCountPastTheRemainingBytesIsRefused() {
        ByteBuffer mesh = copy("mesh");
        // Would allocate a billion surfaces if it were believed.
        mesh.putInt(4, 1 << 30);
        assertThrows(ProtocolException.class, () -> GameMessages.decode(GameMessages.MESH, mesh));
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
        ByteBuffer world = GameMessages.encodeWorld(big, 1234, 0, 6000, 3, 0.5f, 0.25f, 4);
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
    void anUnknownTypeAndASecondHelloAreRefused() {
        assertThrows(ProtocolException.class, () -> GameMessages.decode((byte) 99, copy("free")));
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
