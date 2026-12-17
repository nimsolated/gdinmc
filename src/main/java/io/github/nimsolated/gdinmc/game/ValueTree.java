package io.github.nimsolated.gdinmc.game;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.jetbrains.annotations.Nullable;

/**
 * An entity's saved data as the game reads it in a saved-data ANSWER (ADR 0007): a value tree, made from the NBT the server sent. A
 * value is {@code [u8 tag]} and its value, little-endian: {@link #INT} an i64, from a byte, short, int or long; {@link #FLOAT} an
 * f64, from a float or double; {@link #TEXT} a u16 byte count and UTF-8; {@link #ARRAY} {@code [u32 n]} then n values;
 * {@link #DICTIONARY} {@code [u32 n]} then n of a text key and a value; {@link #BYTES}, {@link #INTS} and {@link #LONGS}
 * {@code [u32 n]} then n bytes, i32 or i64. The root is a dictionary. Plain Java, so the unit tests run it without the game.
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
        Walk walk = new Walk(into, nbt);
        try {
            walk.compound(1);
            return walk.bytes.available() == 0 ? walk.out : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** One walk through NBT, which is big-endian with its texts in Java's modified UTF-8, as DataInput reads them. */
    private static final class Walk {
        final ByteArrayInputStream bytes;
        final DataInputStream in;
        ByteBuffer out;
        final int start;

        Walk(ByteBuffer into, byte[] nbt) {
            bytes = new ByteArrayInputStream(nbt);
            in = new DataInputStream(bytes);
            out = into.order(ByteOrder.LITTLE_ENDIAN);
            start = into.position();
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
            return GameMessages.cut(in.readUTF().getBytes(StandardCharsets.UTF_8), GameMessages.MAX_TEXT_BYTES);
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

        /** Makes room for {@code count} more bytes of tree, and refuses them past {@link #MAX_BYTES}. */
        void room(long count) throws IOException {
            long end = out.position() + count;
            if (end - start > MAX_BYTES) {
                throw new IOException("Past " + MAX_BYTES + " bytes of tree");
            }
            if (end > out.capacity()) {
                int capacity = (int) Math.min(Math.max(2L * out.capacity(), end), start + (long) MAX_BYTES);
                out = ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN).put(out.flip());
            }
        }
    }
}
