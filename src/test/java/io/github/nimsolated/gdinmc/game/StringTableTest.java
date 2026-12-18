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

    /** The game's MAX_INCOMING_MESSAGE_BYTES in game_connection.gd, which a message's length after its own 4 bytes must not pass. */
    private static final int GAME_MAX_MESSAGE_BYTES = 1 << 21;

    @Test
    void manyLongTextsGoOutInSeveralMessagesUnderTheGamesCapInIndexOrder() {
        StringTable table = new StringTable();
        for (int i = 1; i <= 100; i++) {
            assertEquals(i, table.index("%03d".formatted(i).repeat(20000)), "60,000 bytes each");
        }
        ByteBuffer messages = table.takeUnsent();
        int count = 0;
        int next = 1;
        while (messages.hasRemaining()) {
            int start = messages.position();
            int length = messages.getInt(start);
            assertTrue(length <= GAME_MAX_MESSAGE_BYTES, "a message of " + length + " bytes");
            assertEquals(GameMessages.STRINGS, messages.get(start + Messages.LENGTH_BYTES));
            assertEquals(next, messages.getInt(start + Messages.HEADER_BYTES), "first index");
            next += messages.getInt(start + Messages.HEADER_BYTES + 4);
            messages.position(start + Messages.LENGTH_BYTES + length);
            count++;
        }
        assertTrue(count > 1, count + " message");
        assertEquals(101, next, "every text, once");
    }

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
