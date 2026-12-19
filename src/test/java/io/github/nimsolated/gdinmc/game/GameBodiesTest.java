package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.BodyShape;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

/** The store follows the game's messages in the order the game sent them, across the reader's double buffer. */
class GameBodiesTest {

    private final GameBodies bodies = new GameBodies();
    private final GameBodies.Inbox inbox = new GameBodies.Inbox();

    @Test
    void aBodyIsPlacedUntilItsIdIsFreed() throws ProtocolException {
        Body body = body(4);
        inbox.add(body);
        inbox.addTransforms(transforms(4, 1, 2, 3));
        inbox.replay(bodies);
        assertSame(body, bodies.body(4));
        assertTrue(bodies.placed(4));
        assertEquals(1, bodies.count());
        assertEquals(1f, bodies.transform(4, 9));

        inbox.add(new Free(GameMessages.FREE_OBJECT, 4));
        inbox.replay(bodies);
        assertNull(bodies.body(4));
        assertFalse(bodies.live(4));
        assertEquals(0, bodies.count());
    }

    @Test
    void aFreedIdIsReusedFromScratch() throws ProtocolException {
        inbox.add(body(0));
        inbox.addTransforms(transforms(0, 1, 2, 3));
        inbox.replay(bodies);
        inbox.add(new Free(GameMessages.FREE_OBJECT, 0));
        inbox.add(body(0));
        inbox.replay(bodies);
        assertTrue(bodies.live(0));
        assertEquals(1, bodies.count());
        assertFalse(bodies.placed(0), "The new body 0 has no transform of its own yet");
    }

    @Test
    void aTransformForAnIdThatIsNotLiveIsIgnored() throws ProtocolException {
        inbox.addTransforms(transforms(4, 1, 2, 3));
        inbox.replay(bodies);
        assertFalse(bodies.live(4));
        assertEquals(0, bodies.transformChanges());
    }

    @Test
    void aTickWithNoTransformsKeepsTheLastOne() throws ProtocolException {
        inbox.add(body(1));
        inbox.addTransforms(transforms(1, 1, 2, 3));
        inbox.replay(bodies);
        inbox.replay(bodies);
        inbox.replay(bodies);
        assertEquals(3f, bodies.transform(1, 11));
        assertEquals(1, bodies.transformChanges());
    }

    @Test
    void transformsAndMessagesReplayInStreamOrder() throws ProtocolException {
        inbox.add(body(2));
        inbox.addTransforms(transforms(2, 1, 0, 0));
        // Freed after its first transform and before its second, so the second names a body that is gone.
        inbox.add(new Free(GameMessages.FREE_OBJECT, 2));
        inbox.addTransforms(transforms(2, 9, 9, 9));
        inbox.add(body(2));
        inbox.addTransforms(transforms(2, 5, 0, 0));
        inbox.replay(bodies);
        assertEquals(5f, bodies.transform(2, 9));
        assertEquals(2, bodies.transformChanges(), "The transform between the FREE and the new BODY is ignored");
        assertTrue(bodies.placed(2));
    }

    private static Body body(int id) {
        return new Body(id, 1, 0, new BodyShape[] {new BodyShape(GameMessages.SHAPE_SPHERE, new float[12], new float[] {1})});
    }

    /** A TRANSFORMS payload with one unturned entry. */
    private static ByteBuffer transforms(int id, float x, float y, float z) {
        ByteBuffer payload = ByteBuffer.allocate(4 + 52).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(id);
        for (float value : new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, x, y, z}) {
            payload.putFloat(value);
        }
        return payload.flip();
    }
}
