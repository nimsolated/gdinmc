package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class QueriesTest {

    /** Facing north, the game's axes are the world's, from the origin (10.5, -60, -4.2). */
    private static final Placement PLACEMENT = new Placement(10.5, -60, -4.2, 180f);
    /** A "not found" ANSWER: header, request, kind and the found byte. */
    private static final int NOT_FOUND_BYTES = 5 + 4 + 1 + 1;

    @Test
    void aQueryIsReadAtTheWorldBlockItsPointFallsInWhenTheClientAnswers() throws ProtocolException {
        Queries queries = new Queries();
        assertNull(queries.add(query(7, GameMessages.QUERY_BLOCK, 1.5f, -2, 0.25f)));
        List<String> reads = new ArrayList<>();
        ByteBuffer answers = queries.answer((kind, x, y, z, values) -> {
            reads.add("%d at %d, %d, %d".formatted(kind, x, y, z));
            values[0] = 1;
            values[1] = 2;
            values[2] = 3;
            return 3;
        }, PLACEMENT, ByteBuffer.allocate(0));
        // The point is the world's (12, -62, -3.95).
        assertEquals(List.of("1 at 12, -62, -4"), reads);
        assertArrayEquals(answer(7, GameMessages.QUERY_BLOCK, new int[] {1, 2, 3}, 3), bytes(answers.flip()));
        assertEquals(0, queries.answer((kind, x, y, z, values) -> 1, PLACEMENT, ByteBuffer.allocate(0)).position(),
                "nothing waits once answered");
    }

    @Test
    void aQueryWhereNoChunkIsLoadedAndOneAtNoPointAreAnsweredNotFound() throws ProtocolException {
        Queries queries = new Queries();
        queries.add(query(3, GameMessages.QUERY_BIOME, 0, 0, 0));
        queries.add(query(4, GameMessages.QUERY_LIGHT, Float.NaN, 0, 0));
        int[] reads = {0};
        ByteBuffer answers = queries.answer((kind, x, y, z, values) -> {
            reads[0]++;
            return 0;
        }, PLACEMENT, ByteBuffer.allocate(0));
        assertEquals(1, reads[0], "a point that is NaN reads nothing");
        ByteBuffer expected = ByteBuffer.allocate(2 * NOT_FOUND_BYTES).put(answer(3, GameMessages.QUERY_BIOME, new int[0], 0))
                .put(answer(4, GameMessages.QUERY_LIGHT, new int[0], 0));
        assertArrayEquals(expected.array(), bytes(answers.flip()));
    }

    @Test
    void aSavedDataQueryGoesToTheReaderToAskAndOneItCannotAskIsAnsweredNotFound() throws ProtocolException {
        Queries queries = new Queries();
        for (int request = 5; request <= 6; request++) {
            queries.add(ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).putInt(request).put((byte) GameMessages.QUERY_SAVED_DATA)
                    .putInt(40 + request).flip());
        }
        List<String> asked = new ArrayList<>();
        ByteBuffer answers = queries.answer(new Queries.Reader() {
            @Override
            public int read(int kind, int x, int y, int z, int[] values) {
                throw new AssertionError("a saved-data query is about no point");
            }

            @Override
            public boolean savedData(int request, int entity) {
                asked.add(request + " about " + entity);
                return request == 5;
            }
        }, PLACEMENT, ByteBuffer.allocate(0));
        assertEquals(List.of("5 about 45", "6 about 46"), asked);
        assertArrayEquals(answer(6, GameMessages.QUERY_SAVED_DATA, new int[0], 0), bytes(answers.flip()), "only 6 is answered now");
    }

    @Test
    void pastTheCapAQueryIsAnsweredNotFoundAtOnceAndTheOthersStillWait() throws ProtocolException {
        Queries queries = new Queries();
        for (int i = 0; i < Queries.MAX_WAITING; i++) {
            assertNull(queries.add(query(i, GameMessages.QUERY_BLOCK, i, 0, 0)));
        }
        ByteBuffer refusal = queries.add(query(Queries.MAX_WAITING, GameMessages.QUERY_LIGHT, 0, 0, 0));
        assertArrayEquals(answer(Queries.MAX_WAITING, GameMessages.QUERY_LIGHT, new int[0], 0), bytes(refusal));
        int[] reads = {0};
        queries.answer((kind, x, y, z, values) -> {
            reads[0]++;
            return 0;
        }, PLACEMENT, ByteBuffer.allocate(0));
        assertEquals(Queries.MAX_WAITING, reads[0]);
    }

    @Test
    void queriesHandedOverFromAnotherThreadComeOutWholeAndInOrder() throws Exception {
        Queries queries = new Queries();
        // Never past the cap, so every query waits for an answer.
        int total = Queries.MAX_WAITING;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            try {
                for (int i = 0; i < total; i++) {
                    queries.add(query(i, GameMessages.QUERY_BLOCK, i, 2 * i, -i));
                }
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        int[] next = {0};
        List<String> wrong = new ArrayList<>();
        Queries.Reader inOrder = (kind, x, y, z, values) -> {
            int i = next[0]++;
            if (kind != GameMessages.QUERY_BLOCK || x != i || y != 2 * i || z != -i) {
                wrong.add("query %d read kind %d at %d, %d, %d".formatted(i, kind, x, y, z));
            }
            return 0;
        };
        Placement atTheOrigin = new Placement(0, 0, 0, 180f);
        ByteBuffer answers = ByteBuffer.allocate(0);
        reader.start();
        long deadline = System.currentTimeMillis() + 5_000;
        while (next[0] < total && System.currentTimeMillis() < deadline) {
            answers = queries.answer(inOrder, atTheOrigin, answers);
        }
        reader.join();
        assertNull(failure.get());
        assertEquals(List.of(), wrong);
        assertEquals(total, next[0]);
        answers.flip();
        for (int i = 0; i < total; i++) {
            assertEquals(i, answers.getInt(i * NOT_FOUND_BYTES + 5), "the request of answer " + i);
        }
        assertEquals(total * NOT_FOUND_BYTES, answers.limit());
    }

    private static ByteBuffer query(int request, int kind, float x, float y, float z) {
        return ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN).putInt(request).put((byte) kind).putFloat(x).putFloat(y)
                .putFloat(z).flip();
    }

    private static byte[] answer(int request, int kind, int[] values, int count) {
        return bytes(GameMessages.appendAnswer(ByteBuffer.allocate(0), request, kind, values, count).flip());
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
