package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.reading.ReadRules;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Saved data's NBT walked into the game's value tree: a pig's arrives, and NBT too deep, too big as a tree or broken does not. An object
 * path's value arrives as its own tree, and one too deep or too big does not.
 */
class ValueTreeTest {

    /** A saved-data ANSWER without its tree: the length, the type, the request, the kind and the found byte. */
    private static final int HEADER_BYTES = 4 + 1 + 4 + 1 + 1;
    /** The game's MAX_INCOMING_MESSAGE_BYTES in game_connection.gd, which a message's length after its own 4 bytes must not pass. */
    private static final int GAME_MAX_MESSAGE_BYTES = 1 << 21;
    // NBT's types.
    private static final int BYTE = 1;
    private static final int SHORT = 2;
    private static final int INT = 3;
    private static final int FLOAT = 5;
    private static final int DOUBLE = 6;
    private static final int BYTE_ARRAY = 7;
    private static final int STRING = 8;
    private static final int LIST = 9;
    private static final int COMPOUND = 10;
    private static final int INT_ARRAY = 11;

    @Test
    void aPigsSavedDataArrivesWithItsHealthAsAFloatAndItsUuidAsFourInts() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream nbt = new DataOutputStream(bytes);
        doubles(nbt, "Motion", 0, -0.0784000015258789, 0);
        named(nbt, BYTE, "Invulnerable").writeByte(0);
        named(nbt, FLOAT, "Health").writeFloat(10);
        named(nbt, LIST, "Attributes").writeByte(COMPOUND);
        nbt.writeInt(1);
        named(nbt, DOUBLE, "base").writeDouble(0.25);
        named(nbt, STRING, "id").writeUTF("minecraft:generic.movement_speed");
        nbt.writeByte(0);
        named(nbt, COMPOUND, "Brain");
        named(nbt, COMPOUND, "memories").writeByte(0);
        nbt.writeByte(0);
        named(nbt, SHORT, "Air").writeShort(300);
        named(nbt, INT, "Age").writeInt(0);
        named(nbt, LIST, "ArmorItems").writeByte(COMPOUND);
        nbt.writeInt(4);
        for (int i = 0; i < 4; i++) {
            nbt.writeByte(0);
        }
        doubles(nbt, "Pos", 3.5, -60, 7.5);
        named(nbt, INT_ARRAY, "UUID").writeInt(4);
        for (int part : new int[] {1, 2, 3, 5}) {
            nbt.writeInt(part);
        }
        nbt.writeByte(0);

        ByteBuffer answer = GameMessages.appendSavedData(ByteBuffer.allocate(0), 3, bytes.toByteArray()).flip();
        assertEquals(answer.limit() - 4, answer.order(ByteOrder.LITTLE_ENDIAN).getInt(0));
        assertEquals(1, answer.get(10), "found");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) read(answer.position(HEADER_BYTES));
        assertEquals(answer.limit(), answer.position(), "the tree ends the message");
        assertEquals(10.0, data.get("Health"));
        assertArrayEquals(new int[] {1, 2, 3, 5}, (int[]) data.get("UUID"));
        assertEquals(List.of(3.5, -60.0, 7.5), data.get("Pos"));
        assertEquals(300L, data.get("Air"));
        assertEquals(List.of(Map.of("base", 0.25, "id", "minecraft:generic.movement_speed")), data.get("Attributes"));
        assertEquals(Map.of("memories", Map.of()), data.get("Brain"));
        assertEquals(List.of(Map.of(), Map.of(), Map.of(), Map.of()), data.get("ArmorItems"));
        assertEquals(10, data.size());
    }

    @Test
    void aTreeAtTheDeepestLevelArrivesAndOneLevelDeeperIsNotFound() throws IOException {
        assertEquals(1, found(nested(ValueTree.MAX_DEPTH)));
        assertEquals(0, found(nested(ValueTree.MAX_DEPTH + 1)));
    }

    /**
     * 512 KiB of NBT built to grow the most as a tree: a list of bytes, one byte each in NBT and nine in the tree, and a list of
     * empty compounds, one and five. Each would pass the cap, and is "not found".
     */
    @Test
    void savedDataOfTheMostGrowingKindIsNotFound() throws IOException {
        for (int[] kind : new int[][] {{BYTE, 9}, {COMPOUND, 5}}) {
            // The root compound's entry is its type, an empty name, the list's type and count, then the end mark: 9 bytes.
            int count = ReadRules.MAX_SAVED_DATA_BYTES - 9;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream nbt = new DataOutputStream(bytes);
            named(nbt, LIST, "").writeByte(kind[0]);
            nbt.writeInt(count);
            nbt.write(new byte[count]);
            nbt.writeByte(0);
            assertEquals(ReadRules.MAX_SAVED_DATA_BYTES, bytes.size());
            assertTrue((long) count * kind[1] > ValueTree.MAX_BYTES, "the whole tree would pass the cap");
            assertArrayEquals(notFound(9), bytes(GameMessages.appendSavedData(ByteBuffer.allocate(0), 9, bytes.toByteArray())));
        }
    }

    /** A tree of exactly the cap arrives, in an ANSWER the game takes, and one byte more is "not found": no tree passes the cap. */
    @Test
    void aTreeOfTheCapArrivesInAnAnswerTheGameTakesAndOneByteMoreIsNotFound() throws IOException {
        // The root dictionary's tag and count, the empty key, then the bytes' tag and count: 12 bytes before the bytes.
        ByteBuffer answer = GameMessages.appendSavedData(ByteBuffer.allocate(0), 1, byteArray(ValueTree.MAX_BYTES - 12));
        assertEquals(1, answer.get(10));
        assertEquals(HEADER_BYTES + ValueTree.MAX_BYTES, answer.position());
        assertTrue(answer.position() - 4 <= GAME_MAX_MESSAGE_BYTES);
        assertEquals(0, found(byteArray(ValueTree.MAX_BYTES - 11)));
    }

    @Test
    void nbtThatBreaksItsFormatIsNotFound() throws IOException {
        byte[] whole = nested(2);
        assertEquals(1, found(whole));
        assertEquals(0, found(Arrays.copyOf(whole, whole.length - 1)), "cut short");
        assertEquals(0, found(Arrays.copyOf(whole, whole.length + 1)), "a byte after the end");
        assertEquals(0, found(new byte[] {13, 0, 0, 0}), "an unknown type");
        // A list of ends that says it holds one, and an int array that says it holds more than the bytes left.
        assertEquals(0, found(new byte[] {LIST, 0, 0, 0, 0, 0, 0, 1, 0}));
        assertEquals(0, found(new byte[] {INT_ARRAY, 0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0}));
        assertArrayEquals(notFound(4), bytes(GameMessages.appendSavedData(ByteBuffer.allocate(0), 4, null)), "no data");
    }

    /** NBT of a compound that holds {@code count} bytes in a byte array. */
    @Test
    void aPathsValueArrivesAsItsTreeWithTheTextOfOnlyTheClassesItMayShow() {
        UUID id = new UUID(1, 2);
        Map<Object, Object> value = new LinkedHashMap<>();
        value.put("none", null);
        value.put("on", true);
        value.put("byte", (byte) 3);
        value.put("long", 5L);
        value.put("float", 1.5f);
        value.put("text", "hi");
        value.put("enum", TimeUnit.SECONDS);
        value.put(TimeUnit.DAYS, id);
        value.put(7, Optional.of(2));
        value.put("empty", Optional.empty());
        value.put("ints", new int[] {1, 2});
        value.put("longs", new long[] {3});
        value.put("list", List.of(1, "a"));
        value.put("array", new String[] {"x"});
        value.put("shown", new Shown());
        value.put(new Hidden(), new Hidden());
        ByteBuffer tree = ValueTree.appendObject(ByteBuffer.allocate(4), value, type -> type == Shown.class, ValueTree.MAX_BYTES);
        assertNotNull(tree);
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("none", null);
        expected.put("on", true);
        expected.put("byte", 3L);
        expected.put("long", 5L);
        expected.put("float", 1.5);
        expected.put("text", "hi");
        expected.put("enum", "SECONDS");
        expected.put("DAYS", id.toString());
        expected.put("7", 2L);
        expected.put("empty", null);
        expected.put("longs", List.of(3L));
        expected.put("list", List.of(1L, "a"));
        expected.put("array", List.of("x"));
        expected.put("shown", Map.of("class", Shown.class.getName(), "text", "shown"));
        expected.put(Hidden.class.getName(), Map.of("class", Hidden.class.getName(), "text", ""));
        @SuppressWarnings("unchecked")
        Map<String, Object> actual = (Map<String, Object>) read(tree.flip());
        assertArrayEquals(new int[] {1, 2}, (int[]) actual.remove("ints"));
        assertEquals(expected, actual);
    }

    @Test
    void aPathsValueTooDeepOrPastItsBytesIsNoTree() {
        List<Object> loop = new ArrayList<>();
        loop.add(loop);
        assertNull(ValueTree.appendObject(ByteBuffer.allocate(4), loop, type -> true, ValueTree.MAX_BYTES));
        String text = "x".repeat(100);
        assertNull(ValueTree.appendObject(ByteBuffer.allocate(4), text, type -> true, 102));
        assertNotNull(ValueTree.appendObject(ByteBuffer.allocate(4), text, type -> true, 103));
    }

    private static final class Shown {
        @Override
        public String toString() {
            return "shown";
        }
    }

    private static final class Hidden {
        @Override
        public String toString() {
            return "a secret";
        }
    }

    private static byte[] byteArray(int count) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream nbt = new DataOutputStream(bytes);
        named(nbt, BYTE_ARRAY, "").writeInt(count);
        nbt.write(new byte[count]);
        nbt.writeByte(0);
        return bytes.toByteArray();
    }

    /** NBT of {@code levels} compounds, each in the one before, the root first. */
    private static byte[] nested(int levels) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream nbt = new DataOutputStream(bytes);
        for (int level = 1; level < levels; level++) {
            named(nbt, COMPOUND, "in");
        }
        for (int level = 0; level < levels; level++) {
            nbt.writeByte(0);
        }
        return bytes.toByteArray();
    }

    private static DataOutputStream named(DataOutputStream nbt, int type, String name) throws IOException {
        nbt.writeByte(type);
        nbt.writeUTF(name);
        return nbt;
    }

    private static void doubles(DataOutputStream nbt, String name, double... values) throws IOException {
        named(nbt, LIST, name).writeByte(DOUBLE);
        nbt.writeInt(values.length);
        for (double value : values) {
            nbt.writeDouble(value);
        }
    }

    private static int found(byte[] nbt) {
        return GameMessages.appendSavedData(ByteBuffer.allocate(0), 1, nbt).get(10);
    }

    private static byte[] notFound(int request) {
        return bytes(GameMessages.appendAnswer(ByteBuffer.allocate(0), request, GameMessages.QUERY_SAVED_DATA, new int[0], 0));
    }

    private static byte[] bytes(ByteBuffer buffer) {
        return Arrays.copyOf(buffer.array(), buffer.position());
    }

    /** The value at the tree's position, as the game reads it, with Java's types. */
    private static Object read(ByteBuffer tree) {
        int tag = tree.get();
        switch (tag) {
            case ValueTree.INT:
                return tree.getLong();
            case ValueTree.FLOAT:
                return tree.getDouble();
            case ValueTree.TEXT:
                return text(tree);
            case ValueTree.ARRAY: {
                List<Object> array = new ArrayList<>();
                for (int i = tree.getInt(); i > 0; i--) {
                    array.add(read(tree));
                }
                return array;
            }
            case ValueTree.DICTIONARY: {
                Map<String, Object> dictionary = new LinkedHashMap<>();
                for (int i = tree.getInt(); i > 0; i--) {
                    dictionary.put(text(tree), read(tree));
                }
                return dictionary;
            }
            case ValueTree.INTS: {
                int[] ints = new int[tree.getInt()];
                for (int i = 0; i < ints.length; i++) {
                    ints[i] = tree.getInt();
                }
                return ints;
            }
            case ValueTree.LONGS: {
                List<Long> longs = new ArrayList<>();
                for (int i = tree.getInt(); i > 0; i--) {
                    longs.add(tree.getLong());
                }
                return longs;
            }
            case ValueTree.NULL:
                return null;
            case ValueTree.BOOL:
                return tree.get() == 1;
            default:
                throw new AssertionError("tag " + tag);
        }
    }

    private static String text(ByteBuffer tree) {
        byte[] utf8 = new byte[Short.toUnsignedInt(tree.getShort())];
        tree.get(utf8);
        return new String(utf8, StandardCharsets.UTF_8);
    }
}
