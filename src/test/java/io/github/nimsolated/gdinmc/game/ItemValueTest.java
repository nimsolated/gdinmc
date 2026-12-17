package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** An item's bytes, which the game reads in place from ENTITIES. */
class ItemValueTest {

    /** The example's item: a worn diamond sword with sharpness 3 and its attack damage modifier. */
    static ItemValue sword() {
        return new ItemValue(9, 1, "Diamond Sword".getBytes(StandardCharsets.UTF_8), 5, 1561, List.of(new ItemValue.Enchantment(10, 3)),
                List.of(new ItemValue.Modifier(11, 6.0, 12, 13)));
    }

    @Test
    void anItemsBytesMatchTheExample() throws IOException {
        assertArrayEquals(example("item"), written(sword()));
        assertEquals(example("item").length, ItemValue.bytes(sword()));
    }

    @Test
    void anEmptySlotIsOneZeroByte() {
        assertArrayEquals(new byte[] {0}, written(null));
        assertEquals(1, ItemValue.bytes(null));
    }

    @Test
    void moreThanAByteOfEnchantmentsOrModifiersIsCut() {
        ItemValue many = new ItemValue(1, 1, new byte[0], 0, 0, Collections.nCopies(300, new ItemValue.Enchantment(2, 1)),
                Collections.nCopies(256, new ItemValue.Modifier(3, 1, 4, 5)));
        byte[] bytes = written(many);
        assertEquals(ItemValue.bytes(many), bytes.length);
        assertEquals(255, Byte.toUnsignedInt(bytes[19]));
        assertEquals(255, Byte.toUnsignedInt(bytes[20 + 8 * 255]));
    }

    private static byte[] written(ItemValue item) {
        ByteBuffer out = ItemValue.write(ByteBuffer.allocate(1 << 16).order(ByteOrder.LITTLE_ENDIAN), item);
        return Arrays.copyOf(out.array(), out.position());
    }

    static byte[] example(String name) throws IOException {
        for (String line : Files.readAllLines(Path.of("bridge", "test", "game_protocol_examples.txt"))) {
            String[] parts = line.split("=");
            if (parts.length == 2 && parts[0].strip().equals(name)) {
                return HexFormat.of().parseHex(parts[1].strip());
            }
        }
        throw new IOException("No example " + name);
    }
}
