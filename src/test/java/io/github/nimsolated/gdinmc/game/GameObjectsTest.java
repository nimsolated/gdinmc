package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.BodyShape;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Instances;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Sprite;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The store follows the game's messages in the order the game sent them, across the reader's double buffer. */
class GameObjectsTest {

    private static final Mesh TRIANGLE = new Mesh(0, new Surface[] {new Surface(new float[] {0, 0, 0, 1, 0, 0, 0, 1, 0},
        new float[9], new float[6], null, new int[] {0, 1, 2})});
    /** A camera's right, up and back looking along -Z. */
    private static final float[] AHEAD = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    private static final float HALF = (float) Math.sqrt(0.5);
    /** Looking along -Z and down by 45 degrees. */
    private static final float[] DOWN_AHEAD = {1, 0, 0, 0, HALF, -HALF, 0, HALF, HALF};
    /** Looking straight down, the top of the view toward -Z. */
    private static final float[] STRAIGHT_DOWN = {1, 0, 0, 0, 0, -1, 0, 1, 0};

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
        replay();
        objects.setBehindTranslucent(0, true);
        inbox.add(new Free(GameMessages.FREE_OBJECT, 0));
        inbox.add(new GameObject(0, 0, true, new int[0]));
        replay();
        assertTrue(objects.live(0));
        assertEquals(1, objects.count());
        assertFalse(objects.draws(0), "The new object 0 has no transform of its own yet");
        assertFalse(objects.behindTranslucent(0), "The new object 0 is not known to be behind water or glass");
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
    void halfwayThroughItsSpanAnObjectIsHalfwayThereAndHalfTurnedWithItsScaleKept() {
        drawnObject();
        objects.applyTransform(0, turned(0, 0), 0, 0);
        objects.applyTransform(0, turned(90, 4), 0, ms(16));
        objects.blend(ms(24));
        assertDrawnAt(turned(45, 2));
    }

    @Test
    void aGapOverATenthOfASecondOrAHiddenObjectJumps() {
        drawnObject();
        objects.applyTransform(0, turned(0, 0), 0, 0);
        objects.applyTransform(0, turned(0, 4), 0, ms(101));
        assertDrawnAt(turned(0, 4));
        assertEquals(0, objects.blending());

        objects.apply(new GameObject(0, 0, false, new int[0]));
        objects.applyTransform(0, turned(0, 8), 0, ms(117));
        assertDrawnAt(turned(0, 8));
        assertEquals(0, objects.blending());
    }

    @Test
    void aTransformThatComesMidBlendBlendsOnFromWhereTheObjectIsDrawn() {
        drawnObject();
        objects.applyTransform(0, turned(0, 0), 0, 0);
        objects.applyTransform(0, turned(0, 16), 0, ms(16));
        objects.blend(ms(24));
        assertDrawnAt(turned(0, 8));
        // 8 ms after the last, so the span averages from 16 ms to 14.
        objects.applyTransform(0, turned(0, 40), 0, ms(24));
        objects.blend(ms(24));
        assertDrawnAt(turned(0, 8));
        objects.blend(ms(31));
        assertDrawnAt(turned(0, 24));
    }

    @Test
    void anObjectPastItsSpanLeavesTheBlend() {
        drawnObject();
        objects.applyTransform(0, turned(0, 0), 0, 0);
        objects.applyTransform(0, turned(0, 1), 0, ms(16));
        assertEquals(1, objects.blending());
        objects.blend(ms(40));
        assertDrawnAt(turned(0, 1));
        assertEquals(0, objects.blending());
        assertEquals(1f, objects.transform(0, 9), "The target is the game's newest transform");
    }

    @Test
    void aMirroredBasisBlendsByColumns() {
        drawnObject();
        objects.applyTransform(0, new float[] {-1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0}, 0, 0);
        // The same mirror a quarter turn about +Y on.
        objects.applyTransform(0, new float[] {0, 0, 1, 0, 1, 0, 1, 0, 0, 0, 0, 0}, 0, ms(16));
        objects.blend(ms(24));
        assertDrawnAt(new float[] {-0.5f, 0, 0.5f, 0, 1, 0, 0.5f, 0, 0.5f, 0, 0, 0});
    }

    private void drawnObject() {
        objects.apply(TRIANGLE);
        objects.apply(new GameObject(0, 0, true, new int[0]));
    }

    private void assertDrawnAt(float[] expected) {
        float[] drawn = new float[12];
        objects.placement(0, AHEAD, drawn);
        assertArrayEquals(expected, drawn, 1e-5f);
    }

    private static long ms(long millis) {
        return millis * 1_000_000L;
    }

    /** Turned {@code degrees} about +Y, scaled 2, 1 and 3 along its own axes, at (x, 0, 0). */
    private static float[] turned(double degrees, float x) {
        float cos = (float) Math.cos(Math.toRadians(degrees));
        float sin = (float) Math.sin(Math.toRadians(degrees));
        return new float[] {2 * cos, 0, -2 * sin, 0, 1, 0, 3 * sin, 0, 3 * cos, x, 0, 0};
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

    @Test
    void aMultiMeshTakesANewInstanceCountAndItsBoundsCoverEveryInstance() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(0, 0, true, new int[0]));
        inbox.add(new Instances(0, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 5, 0, 0,
            1, 0, 0, 0, 1, 0, 0, 0, 1, -5, 0, 0}, null));
        inbox.addTransforms(transforms(0, 0, 10, 0));
        replay();
        assertEquals(3, objects.instanceCount(0));
        double[] box = new double[6];
        objects.bounds(0, box);
        assertArrayEquals(new double[] {-5, 10, 0, 6, 11, 0}, box);

        // The node moves and turns a quarter about +Y: basis.x (0, 0, -1), basis.z (1, 0, 0), at (10, 0, 0).
        inbox.addTransforms(transform(0, new float[] {0, 0, -1, 0, 1, 0, 1, 0, 0, 10, 0, 0}));
        replay();
        settle();
        objects.bounds(0, box);
        assertArrayEquals(new double[] {10, 0, -6, 10, 1, 5}, box, "The instances' box follows the node");

        // The mesh changes to a triangle twice the size.
        inbox.add(new Mesh(0, new Surface[] {new Surface(new float[] {0, 0, 0, 2, 0, 0, 0, 2, 0}, new float[9], new float[6], null,
            new int[] {0, 1, 2})}));
        inbox.addTransforms(transforms(0, 0, 10, 0));
        replay();
        settle();
        objects.bounds(0, box);
        assertArrayEquals(new double[] {-5, 10, 0, 7, 12, 0}, box, "The instances' box follows the mesh");

        inbox.add(new Instances(0, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 2, 0, 0}, null));
        replay();
        assertEquals(1, objects.instanceCount(0));
        objects.bounds(0, box);
        assertArrayEquals(new double[] {2, 10, 0, 4, 12, 0}, box);

        inbox.add(new Instances(0, new float[0], null));
        replay();
        assertFalse(objects.draws(0), "A MultiMesh with no instances draws nothing");
    }

    @Test
    void theNewestPointsWinAndPlaceTheMeshWithoutItsTransform() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(2, 0, true, new int[0]));
        inbox.addTransforms(transforms(2, 100, 0, 0));
        inbox.addPoints(points(2, 0, 0, 0, 1, 0, 0, 0, 1, 0));
        inbox.addPoints(points(2, 5, 0, 0, 6, 0, 0, 5, 2, 0));
        replay();
        assertEquals(3, objects.pointCount(2));
        assertArrayEquals(new float[] {5, 0, 0, 6, 0, 0, 5, 2, 0}, objects.points(2));
        assertTrue(objects.takePointsMoved(2));
        assertFalse(objects.takePointsMoved(2), "Taking the change clears it");
        float[] placed = new float[GameMessages.TRANSFORM_FLOATS];
        objects.placement(2, AHEAD, placed);
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0}, placed, "The points are in the game's space already");
        double[] box = new double[6];
        objects.bounds(2, box);
        assertArrayEquals(new double[] {5, 0, 0, 6, 2, 0}, box);

        replay();
        assertFalse(objects.takePointsMoved(2), "A frame with no POINTS keeps the last ones");
        assertEquals(3, objects.pointCount(2));
    }

    @Test
    void pointsFromBeforeAnObjectsObjectOrFreeAndPointsOfTheWrongCountAreDropped() throws ProtocolException {
        inbox.add(TRIANGLE);
        inbox.add(new GameObject(2, 0, true, new int[0]));
        inbox.addPoints(points(2, 0, 0, 0, 1, 0, 0));
        replay();
        assertEquals(0, objects.pointCount(2), "Two points for a three vertex surface");

        inbox.addPoints(points(2, 0, 0, 0, 1, 0, 0, 0, 1, 0));
        inbox.add(new GameObject(2, -1, true, new int[0]));
        replay();
        assertEquals(0, objects.pointCount(2), "The points came before the OBJECT that took the mesh away");

        inbox.add(new GameObject(2, 0, true, new int[0]));
        inbox.addPoints(points(2, 0, 0, 0, 1, 0, 0, 0, 1, 0));
        inbox.add(new Free(GameMessages.FREE_OBJECT, 2));
        inbox.add(new GameObject(2, 0, true, new int[0]));
        replay();
        assertEquals(0, objects.pointCount(2), "The points were for the object freed before this one");

        inbox.addPoints(points(2, 0, 0, 0, 1, 0, 0, 0, 1, 0));
        replay();
        inbox.add(new GameObject(2, 0, false, new int[0]));
        replay();
        assertEquals(3, objects.pointCount(2), "An OBJECT that keeps the mesh keeps the points");
        inbox.add(new Free(GameMessages.FREE_OBJECT, 2));
        inbox.add(new GameObject(2, 0, true, new int[0]));
        replay();
        assertEquals(0, objects.pointCount(2), "A new object at the id starts with none");
    }

    @Test
    void normalsComeFromThePositionsAndADegenerateVertexKeepsItsOwn() {
        // Two counter-clockwise triangles seen from +Y, then a third vertex of nothing but a triangle with no area.
        float[] positions = {0, 0, 0, 0, 0, 1, 1, 0, 1, 1, 0, 0, 5, 5, 5};
        int[] indices = {0, 1, 2, 0, 2, 3, 4, 4, 4};
        float[] fallback = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0};
        float[] out = new float[15];
        GameObjects.normals(positions, 5, indices, fallback, out);
        assertArrayEquals(new float[] {0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0}, out);

        // Vertex 3 moved to (0, -1, 0): the second face's normal is (1, 0, -1) with its larger area, and the two vertices both faces
        // share sum them, each face by its area.
        positions[9] = 0;
        positions[10] = -1;
        GameObjects.normals(positions, 5, indices, fallback, out);
        float third = (float) Math.sqrt(1 / 3.0);
        float half = (float) Math.sqrt(0.5);
        assertArrayEquals(new float[] {third, third, -third, 0, 1, 0, third, third, -third, half, 0, -half, 1, 0, 0}, out, 1e-6f);
    }

    @Test
    void theNormalMatrixIsTheInverseTransposeEvenForATinyNode() {
        float[] out = new float[9];
        // Sheared, scaled and mirrored, columns (2, 0, 0), (1, 3, 0) and (0, 0, -0.5).
        GameObjects.normalMatrix(new float[] {2, 0, 0, 1, 3, 0, 0, 0, -0.5f}, out);
        assertArrayEquals(new float[] {0.5f, -1 / 6f, 0, 0, 1 / 3f, 0, 0, 0, -2}, out, 1e-6f);
        GameObjects.normalMatrix(new float[] {1e-4f, 0, 0, 0, 1e-4f, 0, 0, 0, 1e-4f}, out);
        assertArrayEquals(new float[] {1e4f, 0, 0, 0, 1e4f, 0, 0, 0, 1e4f}, out, 1e-1f);
    }

    @Test
    void aFlatBasisTurnsNormalsByItsRotation() {
        float[] out = new float[9];
        // A node turned a quarter about +Y and scaled (2, 0, 3): its x and z keep their direction, and its lost y is up.
        GameObjects.normalMatrix(new float[] {0, 0, -2, 0, 0, 0, 3, 0, 0}, out);
        assertArrayEquals(new float[] {0, 0, -1, 0, 1, 0, 1, 0, 0}, out, 1e-6f);
        // A node turned 45 degrees about +X under a parent scaled (1, 0, 1): its y and z are both along z, so its z is the one lost.
        float half = (float) Math.sqrt(0.5);
        GameObjects.normalMatrix(new float[] {1, 0, 0, 0, 0, half, 0, 0, half}, out);
        assertArrayEquals(new float[] {1, 0, 0, 0, 0, 1, 0, -1, 0}, out, 1e-6f);
        // Scaled to 0 on two axes or all three, the mesh draws as a line or a point.
        GameObjects.normalMatrix(new float[] {0, 0, 0, 0, 5, 0, 0, 0, 0}, out);
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1}, out);
        GameObjects.normalMatrix(new float[9], out);
        assertArrayEquals(new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1}, out);
    }

    @Test
    void theInstanceTexelsHoldEachTransformAndColourWhereTheShaderReadsThem() {
        // 300 instances, so the last lie on the texture's second row. The basis has no symmetry, so a column read as a row shows.
        int count = 300;
        float[] transforms = new float[count * GameMessages.TRANSFORM_FLOATS];
        float[] colours = new float[count * 4];
        for (int i = 0; i < count; i++) {
            System.arraycopy(new float[] {1, 2, 3, 4, 5, 6, 7, 8, 9, i, -i, 0.5f}, 0, transforms, i * GameMessages.TRANSFORM_FLOATS, 12);
            System.arraycopy(new float[] {i / 300f, 0.25f, 0.5f, 1}, 0, colours, i * 4, 4);
        }
        FloatBuffer texture = FloatBuffer.allocate(2 * GameObjects.INSTANCE_TEXTURE_WIDTH * 4);
        GameObjects.instanceTexels(new Instances(0, transforms, colours), count, texture);
        float[] point = {1, -2, 0.5f};
        for (int i = 0; i < count; i++) {
            // As game_object.vsh reads instance i: 4 texels from x = i % 256 * 4 on row y = i / 256 of a texture 1024 texels wide.
            int first = (i / 256 * 1024 + i % 256 * 4) * 4;
            int t = i * GameMessages.TRANSFORM_FLOATS;
            for (int row = 0; row < 3; row++) {
                int at = first + row * 4;
                float read = texture.get(at) * point[0] + texture.get(at + 1) * point[1] + texture.get(at + 2) * point[2]
                        + texture.get(at + 3);
                // Godot's basis columns times the point, then the origin.
                float placed = transforms[t + row] * point[0] + transforms[t + 3 + row] * point[1] + transforms[t + 6 + row] * point[2]
                        + transforms[t + 9 + row];
                assertEquals(placed, read, 1e-4f, "Instance %d, row %d".formatted(i, row));
            }
            for (int c = 0; c < 4; c++) {
                assertEquals(colours[i * 4 + c], texture.get(first + 12 + c), "Instance %d's colour".formatted(i));
            }
        }

        GameObjects.instanceTexels(new Instances(0, transforms, null), 1, texture);
        for (int c = 0; c < 4; c++) {
            assertEquals(1f, texture.get(12 + c), "A MultiMesh without colours is white");
        }
    }

    @Test
    void aSpriteLaysItsQuadOnItsAxisAndForgetsItWhenFreed() throws ProtocolException {
        inbox.add(new GameObject(2, -1, true, new int[] {0}));
        inbox.addTransforms(transforms(2, 10, 0, 0));
        // Facing along Y, a quad 2 wide and 4 high whose corner is at (1, 3) on the plane.
        inbox.add(new Sprite(2, 0, 1, new float[] {1, 3, 2, 4}, new float[] {1, 1, 0, 0}, GameMessages.BILLBOARD_DISABLED));
        replay();
        assertTrue(objects.draws(2));
        assertEquals(-1, objects.instanceCount(2));
        float[] placement = new float[12];
        objects.placement(2, DOWN_AHEAD, placement);
        // Godot lays a Y sprite's width along +X and its height along -Z, facing +Y.
        assertArrayEquals(new float[] {2, 0, 0, 0, 0, -4, 0, 1, 0, 11, 0, -3}, placement);
        double[] box = new double[6];
        objects.bounds(2, box);
        assertArrayEquals(new double[] {11, 0, -7, 13, 0, -3}, box);

        inbox.add(new Sprite(2, -1, 2, new float[] {0, 0, 1, 1}, new float[] {1, 1, 0, 0}, GameMessages.BILLBOARD_DISABLED));
        replay();
        assertFalse(objects.draws(2), "A sprite with no texture draws nothing");

        inbox.add(new Free(GameMessages.FREE_OBJECT, 2));
        inbox.add(new GameObject(2, 0, true, new int[0]));
        replay();
        assertNull(objects.sprite(2), "The new object 2 is not the old sprite");
    }

    @Test
    void anEnabledBillboardFacesTheCameraWithItsNodesScaleAndNotItsTurn() throws ProtocolException {
        // Turned a quarter about +X and scaled 2 along its x and 3 along its y, at (1, 2, 3).
        billboard(GameMessages.BILLBOARD_ENABLED, new float[] {2, 0, 0, 0, 0, 3, 0, -1, 0, 1, 2, 3});
        float[] placement = new float[12];
        objects.placement(0, DOWN_AHEAD, placement);
        // The quad's width along the camera's right, its height along the camera's up and its face toward the camera.
        assertArrayEquals(new float[] {2, 0, 0, 0, 1.5f * HALF, -1.5f * HALF, 0, HALF, HALF, 0, 2 - 0.75f * HALF, 3 + 0.75f * HALF},
                placement, 1e-6f);
    }

    @Test
    void aYBillboardTurnsOnlyAboutUpAndStaysUprightSeenFromStraightAbove() throws ProtocolException {
        billboard(GameMessages.BILLBOARD_FIXED_Y, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0});
        float[] placement = new float[12];
        float[] upright = {1, 0, 0, 0, 0.5f, 0, 0, 0, 1, -0.5f, -0.25f, 0};
        objects.placement(0, DOWN_AHEAD, placement);
        assertArrayEquals(upright, placement, 1e-6f);
        objects.placement(0, STRAIGHT_DOWN, placement);
        assertArrayEquals(upright, placement, 1e-6f, "Straight down, the level right still turns it");
        // Seen from the east, the quad turns to face +X, its width along -Z.
        objects.placement(0, new float[] {0, 0, -1, 0, 1, 0, 1, 0, 0}, placement);
        assertArrayEquals(new float[] {0, 0, -1, 0, 0.5f, 0, 1, 0, 0, 0, -0.25f, 0.5f}, placement, 1e-6f);
    }

    @Test
    void aBillboardsBoundsDoNotDependOnItsTurnAndHoldItsQuadFromAnyView() throws ProtocolException {
        billboard(GameMessages.BILLBOARD_ENABLED, new float[] {2, 0, 0, 0, 2, 0, 0, 0, 2, 10, 0, 0});
        double[] box = new double[6];
        objects.bounds(0, box);
        // Twice as far out as the quad's corners, (0.5, 0.25) from its origin.
        double reach = 2 * Math.sqrt(0.5 * 0.5 + 0.25 * 0.25);
        assertArrayEquals(new double[] {10 - reach, -reach, -reach, 10 + reach, reach, reach}, box, 1e-6);

        // The same node turned a quarter about +Y.
        inbox.addTransforms(transform(0, new float[] {0, 0, -2, 0, 2, 0, 2, 0, 0, 10, 0, 0}));
        replay();
        double[] turned = new double[6];
        objects.bounds(0, turned);
        assertArrayEquals(box, turned, 1e-6);
        float[] placement = new float[12];
        for (float[] camera : new float[][] {AHEAD, DOWN_AHEAD, STRAIGHT_DOWN}) {
            objects.placement(0, camera, placement);
            for (int corner = 0; corner < 4; corner++) {
                for (int i = 0; i < 3; i++) {
                    float at = placement[9 + i] + (corner & 1) * placement[i] + (corner >> 1) * placement[3 + i];
                    assertTrue(at >= box[i] - 1e-6 && at <= box[3 + i] + 1e-6, "Corner %d is out of the box".formatted(corner));
                }
            }
        }
    }

    /** Object 0 as a billboard of {@code mode} facing along Z, a quad from (-0.5, -0.25) 1 wide and 0.5 high, at {@code transform}. */
    private void billboard(int mode, float[] transform) throws ProtocolException {
        inbox.add(new GameObject(0, -1, true, new int[] {0}));
        inbox.addTransforms(transform(0, transform));
        inbox.add(new Sprite(0, 0, 2, new float[] {-0.5f, -0.25f, 1, 0.5f}, new float[] {1, 1, 0, 0}, mode));
        replay();
    }

    /** Ends every blend, so each object is drawn at its newest transform: transforms the inbox takes in a row blend. */
    private void settle() {
        objects.blend(System.nanoTime() + 1_000_000_000L);
    }

    private void replay() {
        inbox.replay(objects, gpu::add);
    }

    /** A POINTS payload for object {@code id}. */
    private static ByteBuffer points(int id, float... xyz) {
        ByteBuffer payload = ByteBuffer.allocate(8 + xyz.length * 4).order(ByteOrder.LITTLE_ENDIAN).putInt(id).putInt(xyz.length / 3);
        for (float value : xyz) {
            payload.putFloat(value);
        }
        return payload.flip();
    }

    /** A TRANSFORMS payload with one unturned entry. */
    private static ByteBuffer transforms(int id, float x, float y, float z) {
        return transform(id, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, x, y, z});
    }

    /** A TRANSFORMS payload with one entry. */
    private static ByteBuffer transform(int id, float[] values) {
        ByteBuffer payload = ByteBuffer.allocate(4 + 52).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(id);
        for (float value : values) {
            payload.putFloat(value);
        }
        return payload.flip();
    }
}
