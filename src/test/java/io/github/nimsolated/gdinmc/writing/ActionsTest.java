package io.github.nimsolated.gdinmc.writing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The body walk on broken bodies, the payload sizes each op takes, and how results grow and cut their details. */
class ActionsTest {

    @Test
    void aBodyThatEndsInsideAnActionOrRunsOnPastItsLastIsRefused() throws ProtocolException {
        ByteBuffer body = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 1);
        body.putInt(5).put((byte) Actions.SET_TIME).putShort((short) 8).putLong(0).flip();
        assertEquals(1, Actions.check(body.duplicate().order(ByteOrder.LITTLE_ENDIAN)));
        assertThrows(ProtocolException.class, () -> Actions.check(body.duplicate().limit(body.limit() - 1)));
        assertThrows(ProtocolException.class, () -> Actions.check(body.duplicate().limit(body.limit() + 1)));
        assertThrows(ProtocolException.class, () -> Actions.check(body.duplicate().limit(1)));
        // A count of two over one action's bytes.
        ByteBuffer twoCounted = body.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        twoCounted.putShort(0, (short) 2);
        assertThrows(ProtocolException.class, () -> Actions.check(twoCounted));
    }

    @Test
    void eachOpTakesOnlyItsOwnPayloadSize() {
        assertTrue(Actions.fits(Actions.SET_TIME, 8));
        assertFalse(Actions.fits(Actions.SET_TIME, 7));
        assertTrue(Actions.fits(Actions.SET_WEATHER, 5));
        assertFalse(Actions.fits(Actions.SET_WEATHER, 8));
        assertFalse(Actions.fits(99, 0));
        // A text needs at least one byte where it names a block, and may be empty as a name, but stays within the cap.
        assertFalse(Actions.fits(Actions.SET_BLOCK, 12));
        assertTrue(Actions.fits(Actions.SET_BLOCK, 12 + Actions.MAX_TEXT_BYTES));
        assertFalse(Actions.fits(Actions.SET_BLOCK, 13 + Actions.MAX_TEXT_BYTES));
        assertTrue(Actions.fits(Actions.CUSTOM_NAME, 5));
        assertFalse(Actions.fits(Actions.CUSTOM_NAME, 6 + Actions.MAX_TEXT_BYTES));
    }

    @Test
    void nestingCountsEveryOpenBracketAlsoInQuotesAndClosesNeverPayForLaterOpens() {
        assertTrue(Actions.nestingWithin("{a:[1,{b:2}],c:{}}", 3));
        assertFalse(Actions.nestingWithin("{a:[1,{b:2}],c:{}}", 2));
        // Quoted text counts too, as a text component in a quoted name is parsed again when the entity loads.
        assertFalse(Actions.nestingWithin("{CustomName:'[[[\"x\"]]]'}", 3));
        assertFalse(Actions.nestingWithin("]]]]{[[[", 3));
        assertTrue(Actions.nestingWithin("", 0));
        assertFalse(Actions.nestingWithin("[".repeat(Actions.MAX_NESTING + 1), Actions.MAX_NESTING));
    }

    @Test
    void aCommandsOutputIsCutAfterItsTwoNumbersAndTheCommandIsNoEntityOp() {
        ByteBuffer results = Actions.appendCommandResult(Actions.startResults(ByteBuffer.allocate(8)), 3, false, -1, "é".repeat(10), 9);
        // 9 bytes of detail: the success and the result, then two whole two-byte characters of the output.
        assertEquals(Actions.RESULT_HEADER_BYTES + 9, results.position() - 2);
        assertEquals(9, results.getInt(2 + 5));
        assertEquals(0, results.get(2 + Actions.RESULT_HEADER_BYTES));
        assertEquals(-1, results.getInt(2 + Actions.RESULT_HEADER_BYTES + 1));
        assertFalse(Actions.targetsEntity(Actions.COMMAND));
        assertFalse(Actions.fits(Actions.COMMAND, 0));
        assertTrue(Actions.fits(Actions.COMMAND, Actions.MAX_TEXT_BYTES));
    }

    @Test
    void entityOpsRunFromTeleportToTheItemEntitysStack() {
        assertFalse(Actions.targetsEntity(Actions.SET_BLOCK));
        assertTrue(Actions.targetsEntity(Actions.TELEPORT));
        assertTrue(Actions.targetsEntity(Actions.ITEM));
        assertFalse(Actions.targetsEntity(Actions.ITEM + 1));
    }

    @Test
    void resultsGrowTheirBufferCountThemselvesAndCutADetailAtAWholeCharacter() {
        ByteBuffer results = Actions.startResults(ByteBuffer.allocate(4));
        results = Actions.appendResult(results, 1, Actions.OK, "", 100);
        // "é" is two bytes, so a budget of 4 bytes keeps "a" and "é" and drops the second "é" whole.
        results = Actions.appendResult(results, 2, Actions.INVALID, "aéé", 4);
        results = Actions.appendResult(results, 3, Actions.INVALID, "x".repeat(Actions.MAX_DETAIL_BYTES + 1), Integer.MAX_VALUE);
        results.flip();
        assertEquals(3, results.getShort());
        assertEquals(1, results.getInt());
        assertEquals(Actions.OK, results.get());
        assertEquals(0, results.getInt());
        assertEquals(2, results.getInt());
        assertEquals(Actions.INVALID, results.get());
        byte[] detail = new byte[results.getInt()];
        results.get(detail);
        assertEquals("aé", new String(detail, StandardCharsets.UTF_8));
        assertEquals(3, results.getInt());
        results.get();
        assertEquals(Actions.MAX_DETAIL_BYTES, results.getInt());
    }
}
