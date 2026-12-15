package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.BodyShape;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The store follows the game's messages in the order the game sent them, across the reader's double buffer. */
class GameObjectsTest {

    private static final Mesh TRIANGLE = new Mesh(0, new Surface[] {new Surface(new float[] {0, 0, 0, 1, 0, 0, 0, 1, 0},
        new float[9], new float[6], null, new int[] {0, 1, 2})});

    private final GameObjects objects = new GameObjects();
    private final GameObjects.Inbox inbox = new GameObjects.Inbox();
    private final List<Message> gpu = new ArrayList<>();

    @Test
    void anObjectIsCreatedUpdatedAndFreed() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(3, 0, true, new int[] {5}));
        inbox.addTransforms(transforms(3, 1, 2, 3));
        replay();
        assertEquals(1, objects.count());
        assertTrue(objects.live(3) && objects.visible(3) && objects.draws(3));
        assertEquals(2f, objects.transform(3, 10));
        assertEquals(5, objects.material(3, 0));
        assertEquals(-1, objects.material(3, 1));
        assertEquals(List.of(TRIANGLE, new GameObject(3, 0, true, new int[] {5})).size(), gpu.size());

        inbox.add(new GameObject(3, 0, false, new int[0]));
        replay();
        assertFalse(objects.visible(3));
        assertFalse(objects.draws(3));
        assertEquals(1, objects.count(), "An OBJECT for a live id updates it");

        inbox.add(new Free(GameMessages.FREE_OBJECT, 3));
        replay();
        assertFalse(objects.live(3));
        assertEquals(0, objects.count());
    }

    @Test
    void aBodyIsPlacedButDrawsNothingUntilItsIdIsFreed() throws ProtocolException {
        Body body = new Body(4, 1, 0, new BodyShape[] {new BodyShape(GameMessages.SHAPE_SPHERE, new float[12], new float[] {1})});
        inbox.add(body);
        inbox.addTransforms(transforms(4, 1, 2, 3));
        replay();
        assertSame(body, objects.body(4));
        assertTrue(objects.placed(4));
        assertFalse(objects.visible(4) || objects.draws(4));
        assertEquals(1f, objects.transform(4, 9));

        inbox.add(new Free(GameMessages.FREE_OBJECT, 4));
        replay();
        assertNull(objects.body(4));
        inbox.add(new GameObject(4, 0, true, new int[0]));
        replay();
        assertNull(objects.body(4), "An OBJECT that reuses the id is no body");
    }

    @Test
    void aFreedIdIsReusedFromScratch() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(0, 0, true, new int[0]));
        inbox.addTransforms(transforms(0, 1, 2, 3));
        inbox.add(new Free(GameMessages.FREE_OBJECT, 0));
        inbox.add(new GameObject(0, 0, true, new int[0]));
        replay();
        assertTrue(objects.live(0));
        assertEquals(1, objects.count());
        assertFalse(objects.draws(0), "The new object 0 has no transform of its own yet");
    }

    @Test
    void aTransformForAnIdThatIsNotLiveIsIgnored() throws ProtocolException {
        inbox.addTransforms(transforms(4, 1, 2, 3));
        replay();
        assertFalse(objects.live(4));
        assertEquals(0, objects.transformChanges());
    }

    @Test
    void aFrameWithNoTransformsKeepsTheLastOne() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(1, 0, true, new int[0]));
        inbox.addTransforms(transforms(1, 1, 2, 3));
        replay();
        replay();
        replay();
        assertEquals(3f, objects.transform(1, 11));
        assertTrue(objects.draws(1));
        assertEquals(1, objects.transformChanges());
    }

    @Test
    void transformsAndMessagesReplayInStreamOrder() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(2, 0, true, new int[0]));
        inbox.addTransforms(transforms(2, 1, 0, 0));
        // Freed after its first transform and before its second, so the second names an object that is gone.
        inbox.add(new Free(GameMessages.FREE_OBJECT, 2));
        inbox.addTransforms(transforms(2, 9, 9, 9));
        inbox.add(new GameObject(2, 0, true, new int[0]));
        inbox.addTransforms(transforms(2, 5, 0, 0));
        replay();
        assertEquals(5f, objects.transform(2, 9));
        assertEquals(2, objects.transformChanges(), "The transform between the FREE and the new OBJECT is ignored");
        assertTrue(objects.draws(2));
    }

    @Test
    void messagesThatComeDuringAReplayWaitForTheNext() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.addTransforms(transforms(0, 1, 0, 0));
        inbox.replay(objects, message -> inbox.add(new GameObject(6, 0, true, new int[0])));
        assertFalse(objects.live(6));
        replay();
        assertTrue(objects.live(6));
    }

    @Test
    void theBoundsFollowTheTransform() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(0, 0, true, new int[0]));
        // A quarter turn about +Y: basis.x (0, 0, -1), basis.z (1, 0, 0), at (10, 0, 0).
        ByteBuffer payload = ByteBuffer.allocate(4 + 52).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0);
        for (float value : new float[] {0, 0, -1, 0, 1, 0, 1, 0, 0, 10, 0, 0}) {
            payload.putFloat(value);
        }
        inbox.addTransforms(payload.flip());
        replay();
        double[] box = new double[6];
        objects.bounds(0, box);
        assertEquals(10, box[0]);
        assertEquals(0, box[1]);
        assertEquals(-1, box[2]);
        assertEquals(10, box[3]);
        assertEquals(1, box[4]);
        assertEquals(0, box[5]);
    }

    private void replay() {
        inbox.replay(objects, gpu::add);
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
