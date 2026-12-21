package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Who may write into a lent buffer when, as a mapped GL buffer the reader writes into after it was deleted would crash the game. */
class FrameBuffersTest {

    private static final int BYTES = 64;

    private final FrameBuffers<String> buffers = new FrameBuffers<>();

    private ByteBuffer fill(String meta) {
        ByteBuffer filled = buffers.next(BYTES);
        buffers.publish(filled.position(BYTES).flip(), meta);
        return filled;
    }

    private ByteBuffer take() {
        AtomicReference<ByteBuffer> taken = new AtomicReference<>();
        assertTrue(buffers.takeNew((picture, meta) -> taken.set(picture)));
        return taken.get();
    }

    @Test
    void theReaderFillsALentBufferThatFitsBeforeItsOwn() {
        ByteBuffer small = ByteBuffer.allocateDirect(BYTES - 1);
        ByteBuffer lent = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(small);
        buffers.lend(lent);
        assertSame(lent, fill("first"));
        assertSame(lent, take());
    }

    @Test
    void aHandedOutBufferWaitsUntilItIsLentAgain() {
        ByteBuffer lent = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(lent);
        fill("first");
        take();
        assertNotSame(lent, fill("second"));
        take();
        buffers.lend(lent);
        assertSame(lent, fill("third"));
    }

    @Test
    void aPictureNeverShownFreesItsBufferForTheNext() {
        ByteBuffer lent = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(lent);
        fill("first");
        // The second picture comes before the first was taken.
        assertNotSame(lent, fill("second"));
        assertSame(lent, fill("third"));
    }

    @Test
    void aBufferWithdrawnWhileTheReaderFillsItIsDoneOnceItLetsGo() {
        ByteBuffer lent = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(lent);
        ByteBuffer filling = buffers.next(BYTES);
        assertFalse(buffers.withdraw(lent));
        buffers.publish(filling.position(BYTES).flip(), "dropped");
        assertTrue(buffers.withdraw(lent));
        assertFalse(buffers.takeNew((picture, meta) -> {
        }), "A withdrawn buffer must not be handed out");
        assertNotSame(lent, fill("second"));
    }

    @Test
    void aReaderThatEndedLetsGoOfItsBuffer() {
        ByteBuffer lent = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(lent);
        buffers.next(BYTES);
        buffers.readerEnded();
        assertTrue(buffers.withdraw(lent));
    }

    @Test
    void withdrawingOneBufferLeavesAnotherWithTheSameBytes() {
        // Both hold zeros, so ByteBuffer.equals takes one for the other.
        ByteBuffer first = ByteBuffer.allocateDirect(BYTES);
        ByteBuffer second = ByteBuffer.allocateDirect(BYTES);
        buffers.lend(first);
        buffers.lend(second);
        assertTrue(buffers.withdraw(second));
        assertSame(first, fill("first"));
        assertNotSame(second, fill("second"));
    }
}
