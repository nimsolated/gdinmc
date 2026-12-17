package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.jetbrains.annotations.Nullable;

/**
 * The block, biome, light and saved-data queries one game asked and the mod has yet to answer. The game's reader thread adds them as they come,
 * and the client tick answers every one that waits, so each answer comes one tick later. The buffers grow and never shrink, so a
 * steady stream of queries allocates nothing.
 */
public final class Queries {

    /** Past this many waiting, a query is answered "not found" at once, so a game that floods them cannot grow the buffer for ever. */
    public static final int MAX_WAITING = 4096;
    /** The most block state properties an ANSWER carries: it counts them in a byte. */
    public static final int MAX_PROPERTIES = 255;

    /** Added to by the reader thread, under this object's lock. */
    private int[] waiting = new int[16 * GameMessages.QUERY_INTS];
    private int count;
    /** A query past the cap, and the "not found" its reader sends at once. Reader thread only. */
    private final int[] refused = new int[GameMessages.QUERY_INTS];
    private ByteBuffer refusal = ByteBuffer.allocate(0);
    /** The client thread's copy of what waited, and its scratch. */
    private int[] answering = new int[0];
    private final double[] point = new double[3];
    private final int[] values = new int[1 + 2 * MAX_PROPERTIES];

    /** Reads Minecraft for the answers, on the client thread. */
    public interface Reader {
        /**
         * Writes the answer to a query of {@code kind} about the world's block x, y, z into {@code values}, as
         * {@link GameMessages#appendAnswer} takes them, and returns how many it wrote: 0 where no chunk is loaded.
         */
        int read(int kind, int x, int y, int z, int[] values);

        /**
         * Asks the server for the saved data of the entity with network id {@code entity}, whose answer goes to the game later. False
         * when it cannot ask, and the game then hears "not found" at once.
         */
        default boolean savedData(int request, int entity) {
            return false;
        }
    }

    /**
     * Called by the reader thread with a QUERY payload. Returns null when the query waits for the next client tick, or, while
     * {@link #MAX_WAITING} already wait, its "not found" ANSWER to send at once.
     */
    public @Nullable ByteBuffer add(ByteBuffer payload) throws ProtocolException {
        synchronized (this) {
            if (count < MAX_WAITING) {
                if (waiting.length < (count + 1) * GameMessages.QUERY_INTS) {
                    waiting = Arrays.copyOf(waiting, waiting.length * 2);
                }
                GameMessages.decodeQuery(payload, waiting, count * GameMessages.QUERY_INTS);
                count++;
                return null;
            }
        }
        GameMessages.decodeQuery(payload, refused, 0);
        refusal = GameMessages.appendAnswer(refusal.clear(), refused[0], refused[1], refused, 0);
        return refusal.flip();
    }

    /**
     * Answers every query that waits, oldest first, through {@code reader} at the block the query's point falls in once
     * {@code placement} turns it into the world. A saved-data query goes to the reader to ask the server. Appends an ANSWER for each to the messages in {@code into}, which is in write mode,
     * and returns {@code into}, or a bigger copy when it had no room. Client thread only.
     */
    public ByteBuffer answer(Reader reader, Placement placement, ByteBuffer into) {
        int taken;
        synchronized (this) {
            taken = count;
            if (answering.length < waiting.length) {
                answering = new int[waiting.length];
            }
            System.arraycopy(waiting, 0, answering, 0, count * GameMessages.QUERY_INTS);
            count = 0;
        }
        for (int at = 0; at < taken * GameMessages.QUERY_INTS; at += GameMessages.QUERY_INTS) {
            if (answering[at + 1] == GameMessages.QUERY_SAVED_DATA) {
                if (!reader.savedData(answering[at], answering[at + 2])) {
                    into = GameMessages.appendAnswer(into, answering[at], GameMessages.QUERY_SAVED_DATA, values, 0);
                }
                continue;
            }
            for (int i = 0; i < 3; i++) {
                point[i] = Float.intBitsToFloat(answering[at + 2 + i]);
            }
            int found = 0;
            // A point the game cannot place, as NaN, is in no chunk.
            if (Double.isFinite(point[0] + point[1] + point[2])) {
                placement.toWorld(point);
                found = reader.read(answering[at + 1], (int) Math.floor(point[0]), (int) Math.floor(point[1]),
                        (int) Math.floor(point[2]), values);
            }
            into = GameMessages.appendAnswer(into, answering[at], answering[at + 1], values, found);
        }
        return into;
    }
}
