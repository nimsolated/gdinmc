package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.writing.Actions;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.jetbrains.annotations.Nullable;

/**
 * The actions one game sent and the client has yet to pass on (ADR 0010). The game's reader thread adds them as they come, and the
 * client tick takes every one that waits. The buffers grow and never shrink, so a steady stream of actions allocates nothing.
 */
public final class ActionQueue {

    /** [P] Past this many bytes waiting, an action is answered {@link Actions#RATE} at once, so a flood cannot grow the buffer for ever. */
    public static final int MAX_WAITING_BYTES = 64 << 10;

    private static final ByteBuffer NO_DETAIL = ByteBuffer.allocate(0);

    /** The waiting actions back to back, each as a body of actions holds it. Added to by the reader thread, under this object's lock. */
    private byte[] waiting = new byte[256];
    private int waitingBytes;
    /** The client thread's copy of what waited. */
    private ByteBuffer taken = ByteBuffer.allocate(0);
    /** The RATE results the reader sends at once. Reader thread only. */
    private ByteBuffer refusals = ByteBuffer.allocate(0);

    /**
     * Called by the reader thread with an ACTIONS payload. Returns null when every action waits for the next client tick, or the
     * ACTION_RESULTS that answer those past {@link #MAX_WAITING_BYTES} with {@link Actions#RATE}, to send at once.
     */
    public @Nullable ByteBuffer add(ByteBuffer payload) throws ProtocolException {
        int count = Actions.check(payload);
        int at = payload.position();
        refusals.clear();
        synchronized (this) {
            for (int i = 0; i < count; i++) {
                int next = Actions.next(payload, at);
                int bytes = next - at;
                if (waitingBytes + bytes <= MAX_WAITING_BYTES) {
                    if (waiting.length < waitingBytes + bytes) {
                        waiting = Arrays.copyOf(waiting, Math.max(waiting.length * 2, waitingBytes + bytes));
                    }
                    payload.get(at, waiting, waitingBytes, bytes);
                    waitingBytes += bytes;
                } else {
                    refusals = GameMessages.appendActionResult(refusals, Actions.request(payload, at), Actions.RATE, NO_DETAIL, 0);
                }
                at = next;
            }
        }
        return refusals.position() == 0 ? null : refusals.flip();
    }

    /**
     * Takes every action that waits, back to back as a body of actions holds them, from the returned buffer's position to its limit.
     * The buffer is reused by the next call. Client thread only.
     */
    public ByteBuffer take() {
        synchronized (this) {
            if (taken.capacity() < waitingBytes) {
                taken = ByteBuffer.allocate(waiting.length).order(ByteOrder.LITTLE_ENDIAN);
            }
            taken.clear().put(waiting, 0, waitingBytes).flip();
            waitingBytes = 0;
        }
        return taken;
    }
}
