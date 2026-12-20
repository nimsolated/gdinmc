package io.github.nimsolated.gdinmc.game;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

/**
 * An entity's saved data as the game reads it in a saved-data ANSWER (ADR 0007): a value tree, made from the NBT the server sent. A
 * value is {@code [u8 tag]} and its value, little-endian: {@link #INT} an i64, from a byte, short, int or long; {@link #FLOAT} an
 * f64, from a float or double; {@link #TEXT} a u16 byte count and UTF-8; {@link #ARRAY} {@code [u32 n]} then n values;
 * {@link #DICTIONARY} {@code [u32 n]} then n of a text key and a value; {@link #BYTES}, {@link #INTS} and {@link #LONGS}
 * {@code [u32 n]} then n bytes, i32 or i64; {@link #NULL} nothing; {@link #BOOL} a u8, 1 for true. Saved data's root is a dictionary;
 * an object path's value (ADR 0010) may be any value. Plain Java, so the unit tests run it without the game.
 */
public final class ValueTree {

    public static final int INT = 1;
    public static final int FLOAT = 2;
    public static final int TEXT = 3;
    public static final int ARRAY = 4;
    public static final int DICTIONARY = 5;
    public static final int BYTES = 6;
    public static final int INTS = 7;
    public static final int LONGS = 8;
    /** [P] */
    public static final int NULL = 9;
    /** [P] */
    public static final int BOOL = 10;
    /** [P] The deepest tree, counting the root dictionary and every array and dictionary in it as a level. */
    public static final int MAX_DEPTH = 64;
    /**
     * [P] The most bytes a tree takes, so its ANSWER, 11 bytes more, stays under the 2,097,152 bytes that the game's
     * {@code game_connection.gd} takes in one message. A tree can be far bigger than its NBT: a byte in a list is one byte of NBT and
     * nine of tree, and an empty compound in a list one and five.
     */
    public static final int MAX_BYTES = (1 << 21) - 1024;

    private ValueTree() {
    }

    /**
     * Appends the tree of {@code nbt}, a compound as {@code CompoundTag.write} writes it, to {@code into}, which is in write mode.
     * Returns {@code into} or a bigger copy, or null when the tree would be deeper than {@link #MAX_DEPTH} or pass
     * {@link #MAX_BYTES}, or the NBT breaks its format. It stops at the first of those, so it never writes past the cap.
     */
    static @Nullable ByteBuffer append(ByteBuffer into, byte[] nbt) {
        Walk walk = new Walk(into, nbt, MAX_BYTES);
        try {
            walk.compound(1);
            return walk.bytes.available() == 0 ? walk.out : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Appends the tree of {@code value}, what an object path gave, to {@code into}, which is in write mode: null, a bool, a number or a
     * text as itself; an enum constant as its name, a uuid as its text and an Optional as its value or null; a list, set, array or map
     * as an array or a dictionary of its elements' trees; anything else as a dictionary of its {@code class} and its {@code text}, which
     * is empty unless {@code showsText} lets its class show it. Returns {@code into} or a bigger copy, or null when the tree would be
     * deeper than {@link #MAX_DEPTH} or pass {@code maxBytes}, or reading an element throws.
     */
    public static @Nullable ByteBuffer appendObject(ByteBuffer into, @Nullable Object value, Predicate<Class<?>> showsText, int maxBytes) {
        Walk walk = new Walk(into, NO_NBT, Math.min(maxBytes, MAX_BYTES));
        try {
            walk.object(value, 1, showsText);
            return walk.out;
        } catch (IOException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static final byte[] NO_NBT = {};

    /** One walk through NBT, which is big-endian with its texts in Java's modified UTF-8, as DataInput reads them, or through objects. */
    private static final class Walk {
        final ByteArrayInputStream bytes;
        final DataInputStream in;
        ByteBuffer out;
        final int start;
        final int maxBytes;

        Walk(ByteBuffer into, byte[] nbt, int maxBytes) {
            bytes = new ByteArrayInputStream(nbt);
            in = new DataInputStream(bytes);
            out = into.order(ByteOrder.LITTLE_ENDIAN);
            start = into.position();
            this.maxBytes = maxBytes;
        }

        /** An object path's value, a level {@code depth} deep if it is an array or a dictionary. */
        void object(@Nullable Object value, int depth, Predicate<Class<?>> showsText) throws IOException {
            switch (value) {
                case null -> {
                    room(1);
                    out.put((byte) NULL);
                }
                case Boolean on -> {
                    room(2);
                    out.put((byte) BOOL).put((byte) (on ? 1 : 0));
                }
                case Byte number -> integer(number);
                case Short number -> integer(number);
                case Integer number -> integer(number);
                case Long number -> integer(number);
                case Float number -> decimal(number);
                case Double number -> decimal(number);
                case CharSequence text -> text(text.toString());
                case Character text -> text(text.toString());
                case Enum<?> constant -> text(constant.name());
                case UUID id -> text(id.toString());
                case Optional<?> optional -> object(optional.orElse(null), depth, showsText);
                case byte[] array -> {
                    room(5L + array.length);
                    out.put((byte) BYTES).putInt(array.length).put(array);
                }
                case int[] array -> {
                    room(5L + (long) Integer.BYTES * array.length);
                    out.put((byte) INTS).putInt(array.length);
                    out.asIntBuffer().put(array);
                    out.position(out.position() + Integer.BYTES * array.length);
                }
                case long[] array -> {
                    room(5L + (long) Long.BYTES * array.length);
                    out.put((byte) LONGS).putInt(array.length);
                    out.asLongBuffer().put(array);
                    out.position(out.position() + Long.BYTES * array.length);
                }
                case Collection<?> elements -> {
                    int countAt = opened(ARRAY, depth);
                    int count = 0;
                    for (Object element : elements) {
                        object(element, depth + 1, showsText);
                        count++;
                    }
                    out.putInt(countAt, count);
                }
                case Map<?, ?> map -> {
                    int countAt = opened(DICTIONARY, depth);
                    int count = 0;
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        Object key = entry.getKey();
                        put(cut(key instanceof Enum<?> constant ? constant.name() : textOf(key, showsText)));
                        object(entry.getValue(), depth + 1, showsText);
                        count++;
                    }
                    out.putInt(countAt, count);
                }
                default -> {
                    if (value.getClass().isArray()) {
                        int countAt = opened(ARRAY, depth);
                        int count = java.lang.reflect.Array.getLength(value);
                        for (int i = 0; i < count; i++) {
                            object(java.lang.reflect.Array.get(value, i), depth + 1, showsText);
                        }
                        out.putInt(countAt, count);
                        return;
                    }
                    int countAt = opened(DICTIONARY, depth);
                    put(cut("class"));
                    text(value.getClass().getName());
                    put(cut("text"));
                    text(showsText.test(value.getClass()) ? value.toString() : "");
                    out.putInt(countAt, 2);
                }
            }
        }

        /** Writes an array's or a dictionary's tag and a count of 0, and returns where the count is, to write once it is known. */
        int opened(int tag, int depth) throws IOException {
            deep(depth);
            room(5);
            out.put((byte) tag);
            int countAt = out.position();
            out.putInt(0);
            return countAt;
        }

        void text(String text) throws IOException {
            room(1);
            out.put((byte) TEXT);
            put(cut(text));
        }

        /** A map key's text: a number, a bool or a text as itself, and anything else as {@link #object} shows it. */
        static String textOf(@Nullable Object key, Predicate<Class<?>> showsText) {
            return key == null || key instanceof CharSequence || key instanceof Number || key instanceof Boolean || key instanceof UUID
                    || showsText.test(key.getClass()) ? String.valueOf(key) : key.getClass().getName();
        }

        static byte[] cut(String text) {
            return GameMessages.cut(text.getBytes(StandardCharsets.UTF_8), GameMessages.MAX_TEXT_BYTES);
        }

        /** A value of NBT type {@code type}, which is a level {@code depth} deep if it is a list or a compound. */
        void value(int type, int depth) throws IOException {
            switch (type) {
                case 1 -> integer(in.readByte());
                case 2 -> integer(in.readShort());
                case 3 -> integer(in.readInt());
                case 4 -> integer(in.readLong());
                case 5 -> decimal(in.readFloat());
                case 6 -> decimal(in.readDouble());
                case 7 -> {
                    int count = count(1);
                    room(5L + count);
                    out.put((byte) BYTES).putInt(count);
                    in.readFully(out.array(), out.arrayOffset() + out.position(), count);
                    out.position(out.position() + count);
                }
                case 8 -> {
                    byte[] text = text();
                    room(1);
                    out.put((byte) TEXT);
                    put(text);
                }
                case 9 -> list(depth);
                case 10 -> compound(depth);
                case 11 -> {
                    int count = count(Integer.BYTES);
                    room(5L + (long) Integer.BYTES * count);
                    out.put((byte) INTS).putInt(count);
                    for (int i = 0; i < count; i++) {
                        out.putInt(in.readInt());
                    }
                }
                case 12 -> {
                    int count = count(Long.BYTES);
                    room(5L + (long) Long.BYTES * count);
                    out.put((byte) LONGS).putInt(count);
                    for (int i = 0; i < count; i++) {
                        out.putLong(in.readLong());
                    }
                }
                default -> throw new IOException("NBT type " + type);
            }
        }

        void list(int depth) throws IOException {
            deep(depth);
            int type = in.readUnsignedByte();
            int count = count(1);
            if (type == 0 && count > 0) {
                throw new IOException("A list of ends");
            }
            room(5);
            out.put((byte) ARRAY).putInt(count);
            for (int i = 0; i < count; i++) {
                value(type, depth + 1);
            }
        }

        void compound(int depth) throws IOException {
            deep(depth);
            room(5);
            out.put((byte) DICTIONARY);
            // NBT ends a compound with a mark rather than count its entries, so the count is written once they are in.
            int countAt = out.position();
            out.putInt(0);
            int count = 0;
            for (int type = in.readUnsignedByte(); type != 0; type = in.readUnsignedByte()) {
                put(text());
                value(type, depth + 1);
                count++;
            }
            out.putInt(countAt, count);
        }

        void integer(long value) throws IOException {
            room(9);
            out.put((byte) INT).putLong(value);
        }

        void decimal(double value) throws IOException {
            room(9);
            out.put((byte) FLOAT).putDouble(value);
        }

        /** A text as UTF-8, cut to what a u16 counts. A Java string can be longer than NBT writes, as the integrated server hands it. */
        byte[] text() throws IOException {
            return cut(in.readUTF());
        }

        void put(byte[] text) throws IOException {
            room(2L + text.length);
            out.putShort((short) text.length).put(text);
        }

        /** An NBT count, checked against the bytes left for its elements of {@code size} bytes. */
        int count(int size) throws IOException {
            int count = in.readInt();
            if (count < 0 || (long) count * size > bytes.available()) {
                throw new IOException("A count past the NBT");
            }
            return count;
        }

        void deep(int depth) throws IOException {
            if (depth > MAX_DEPTH) {
                throw new IOException("Deeper than " + MAX_DEPTH);
            }
        }

        /** Makes room for {@code count} more bytes of tree, and refuses them past {@link #maxBytes}. */
        void room(long count) throws IOException {
            long end = out.position() + count;
            if (end - start > maxBytes) {
                throw new IOException("Past " + maxBytes + " bytes of tree");
            }
            if (end > out.capacity()) {
                int capacity = (int) Math.min(Math.max(2L * out.capacity(), end), start + (long) maxBytes);
                out = ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN).put(out.flip());
            }
        }
    }
}
