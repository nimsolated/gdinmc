package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StringTableTest {

    @Test
    void aTextGetsOneIndexAndGoesOutOnce() {
        StringTable table = new StringTable();
        assertEquals(0, table.index(""));
        assertFalse(table.hasUnsent(), "the game knows the empty text");
        assertEquals(1, table.index("minecraft:oak_stairs"));
        assertEquals(2, table.index("facing"));
        assertEquals(1, table.index("minecraft:oak_stairs"));
        assertTrue(table.hasUnsent());
        ByteBuffer first = table.takeUnsent();
        assertFalse(table.hasUnsent());
        assertEquals(1, first.getInt(Messages.HEADER_BYTES), "first index");
        assertEquals(2, first.getInt(Messages.HEADER_BYTES + 4), "count");
        assertEquals(2, table.index("facing"));
        assertFalse(table.hasUnsent());
        assertEquals(3, table.index("east"));
        ByteBuffer second = table.takeUnsent();
        assertEquals(3, second.getInt(Messages.HEADER_BYTES), "first index");
        assertEquals(1, second.getInt(Messages.HEADER_BYTES + 4), "count");
    }

    @Test
    void aKeyBuildsItsTextOnceAndKeysWithOneTextShareItsIndex() {
        StringTable table = new StringTable();
        List<Object> built = new ArrayList<>();
        Object stairs = new Object();
        Object sameName = new Object();
        assertEquals(1, table.index(stairs, key -> {
            built.add(key);
            return "minecraft:oak_stairs";
        }));
        assertEquals(1, table.index(stairs, key -> {
            built.add(key);
            return "built again";
        }));
        assertEquals(1, table.index(sameName, key -> "minecraft:oak_stairs"));
        assertEquals(List.of(stairs), built);
    }
}
