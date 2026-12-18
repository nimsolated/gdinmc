package io.github.nimsolated.gdinmc.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.BodyShape;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameObjects;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;

/** The Owner's box moving among the game's bodies, tick by tick, in the game's space. */
class OwnerCollisionTest {

    private static final float[] NOT_MOVED = {1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0};
    private static final double GRAVITY = -0.08;
    /** A player's step height. */
    private static final double STEP = 0.6;
    private static final double CLOSE = 1e-6;

    private final GameObjects objects = new GameObjects();
    private final OwnerCollision collision = new OwnerCollision();

    @Test
    void aFallLandsOnABoxTopWithTheMoveCutToTheGap() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.5f, 0), box(2, 1, 2));
        assertArrayEquals(new double[] {0, -0.5, 0}, tick(owner(0, 1.5, 0), 0, -1, 0), CLOSE);
    }

    @Test
    void aBodyWithoutLayer32IsIgnored() {
        body(0, 1, 0, at(0, 0.5f, 0), box(2, 1, 2));
        assertArrayEquals(new double[] {0, -1, 0}, tick(owner(0, 1.5, 0), 0, -1, 0), CLOSE);
    }

    @Test
    void aWalkIntoASteepFaceStopsWithoutClimbing() {
        // The sample's tilted box: its +Z face looks up 30 degrees, too steep to walk on.
        float cos = (float) Math.cos(Math.toRadians(30));
        body(0, OwnerCollision.OWNER_LAYER, 0, new float[] {1, 0, 0, 0, cos, -0.5f, 0, 0.5f, cos, 0, 0, 0}, box(1, 1, 1));
        double[] box = owner(0, 0.25, 2);
        for (int i = 0; i < 20; i++) {
            moveBy(box, tick(box, 0, 0, -0.2));
        }
        assertEquals(0.25, box[1], CLOSE, "the feet stay where they were");
        // The box's lower front edge rests on the face, whose plane is (0, 0.5, cos) . p = 0.5.
        assertEquals((0.5 - 0.5 * 0.25) / cos, box[2], CLOSE);
    }

    @Test
    void noSlideOnAWalkableRamp() {
        float cos = (float) Math.cos(Math.toRadians(20));
        float sin = (float) Math.sin(Math.toRadians(20));
        body(0, OwnerCollision.OWNER_LAYER, 0, new float[] {1, 0, 0, 0, cos, sin, 0, -sin, cos, 0, 0, 0}, box(4, 0.2f, 4));
        double[] box = owner(0, 1, 0);
        for (int i = 0; i < 30; i++) {
            moveBy(box, tick(box, 0, GRAVITY, 0));
        }
        double[] move = tick(box, 0, GRAVITY, 0);
        assertArrayEquals(new double[] {0, 0, 0}, move, CLOSE, "standing still on the ramp");
        assertEquals(-0.3, box[0], CLOSE);
        assertEquals(-0.3, box[2], CLOSE);
    }

    @Test
    void aWallMovedIntoTheBoxPushesItByTheOverlap() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(-0.5f, 1, 0), box(0.2f, 2, 2));
        double[] box = owner(0, 0, 0);
        assertArrayEquals(new double[] {0, 0, 0}, tick(box, 0, 0, 0), CLOSE);
        place(0, at(-0.3f, 1, 0));
        assertArrayEquals(new double[] {0.1, 0, 0}, tick(box, 0, 0, 0), CLOSE);
    }

    @Test
    void aPlatformCarriesTheBoxTurningIncluded() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, -0.1f, 0), box(4, 0.2f, 4));
        double[] box = owner(1, 0, 0);
        moveBy(box, tick(box, 0, GRAVITY, 0));
        assertEquals(0, box[1], CLOSE, "standing on the platform");
        // A quarter turn about +Y, up by 0.5: the spot under the feet, 1 east of the middle, goes 1 north.
        place(0, new float[] {0, 0, -1, 0, 1, 0, 1, 0, 0, 0, 0.4f, 0});
        assertArrayEquals(new double[] {-1, 0.5, -1}, tick(box, 0, GRAVITY, 0), CLOSE);
    }

    @Test
    void anAxisNothingStopsKeepsItsMoveToTheLastBit() {
        // Vanilla takes any change in a move's y, however small, for a landing, and stops the fall.
        double fall = GRAVITY * 0.98;
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.5f, 0), box(2, 1, 2));
        assertArrayEquals(new double[] {0.1, fall, 0.2}, tick(owner(0, 4, 0), 0.1, fall, 0.2), 0);
        body(1, OwnerCollision.OWNER_LAYER, 0, at(5.5f, 5, 0), box(0.2f, 4, 4));
        double[] move = tick(owner(5, 4, 0), 0.3, fall, 0);
        assertEquals(fall, move[1], 0, "falling along the wall");
        assertTrue(move[0] < 0.3, "the wall cuts the move into it");
    }

    @Test
    void aMoveLongerThanOneSubstepDoesNotPassAThinWall() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(1, 1, 0), box(0.05f, 4, 4));
        assertArrayEquals(new double[] {0.975 - 0.3, 0, 0}, tick(owner(0, 0, 0), 2, 0, 0), CLOSE);
    }

    @Test
    void aMovingRigidBodyStopsTheOwnerButNotItsLead() {
        body(0, OwnerCollision.OWNER_LAYER, GameMessages.MOVING_RIGID_BODY, at(1, 0.5f, 0), box(1, 1, 1));
        assertArrayEquals(new double[] {0.2, 0, 0}, tick(owner(0, 0, 0), 0.5, 0, 0), CLOSE);
        assertArrayEquals(new double[] {0.3, 0, 0}, collision.lead, CLOSE);
    }

    @Test
    void aWorldBoundaryIsAFloorEverywhere() {
        body(0, OwnerCollision.OWNER_LAYER, 0, NOT_MOVED, new BodyShape(GameMessages.SHAPE_PLANE, NOT_MOVED, new float[] {0, 1, 0, -1}));
        assertArrayEquals(new double[] {0, -0.5, 0}, tick(owner(1000, -0.5, -1000), 0, -1, 0), CLOSE);
    }

    @Test
    void aTriangleFloorDoesNotCatchTheBoxOnItsSeams() {
        // Two triangles a block for 4 by 4 blocks, so the box crosses seams both along and across its way.
        body(0, OwnerCollision.OWNER_LAYER, 0, NOT_MOVED, new BodyShape(GameMessages.SHAPE_TRIANGLES, NOT_MOVED, floor(4)));
        double[] box = owner(0.5, 0, 0.5);
        for (int i = 0; i < 12; i++) {
            moveBy(box, tick(box, 0.2, GRAVITY, 0.2));
        }
        assertEquals(0, box[1], CLOSE, "on the floor");
        assertEquals(0.5 - 0.3 + 12 * 0.2, box[0], CLOSE, "no seam stopped it");
        assertEquals(0.5 - 0.3 + 12 * 0.2, box[2], CLOSE, "no seam turned it");
    }

    @Test
    void aLowEdgeIsSteppedOntoFromTheGround() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.15f, -1), box(1, 0.3f, 1));
        // Walking, the box's front goes 0.1 past the step's near face at z -0.5.
        assertArrayEquals(new double[] {0, 0.3, -0.3}, tick(owner(0, 0, 0), true, 0, GRAVITY, -0.3), CLOSE);
        // Sneaking, it goes past by less than a substep of the way down sinks, and a push out would take it back off the edge.
        assertArrayEquals(new double[] {0, 0.3, -0.065}, tick(owner(0, 0, -0.19), true, 0, GRAVITY, -0.065), CLOSE);
    }

    @Test
    void anEdgeHigherThanTheStepStopsTheOwner() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.4f, -1), box(1, 0.8f, 1));
        assertArrayEquals(new double[] {0, GRAVITY, -0.2}, tick(owner(0, 0, 0), true, 0, GRAVITY, -0.3), CLOSE);
    }

    @Test
    void noStepInTheAirButInTheTickItLands() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.15f, -1), box(1, 0.3f, 1));
        assertArrayEquals(new double[] {0, -0.1, -0.2}, tick(owner(0, 0.05, 0), false, 0, -0.1, -0.3), CLOSE);
        // A floor under it, which the same fall lands on.
        body(1, OwnerCollision.OWNER_LAYER, 0, at(0, -0.1f, 0), box(4, 0.2f, 4));
        assertArrayEquals(new double[] {0, 0.25, -0.3}, tick(owner(0, 0.05, 0), false, 0, -0.1, -0.3), CLOSE);
    }

    @Test
    void aMovingRigidBodyIsPushedNotSteppedOnto() {
        body(0, OwnerCollision.OWNER_LAYER, GameMessages.MOVING_RIGID_BODY, at(0, 0.15f, -1), box(1, 0.3f, 1));
        assertArrayEquals(new double[] {0, GRAVITY, -0.2}, tick(owner(0, 0, 0), true, 0, GRAVITY, -0.3), CLOSE);
        assertArrayEquals(new double[] {0, 0, -0.1}, collision.lead, CLOSE);
    }

    @Test
    void aStepThatGoesLessFarIsDropped() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.15f, -1), box(1, 0.3f, 1));
        // A beam over the step, clear of the Owner's head but not of the raised box, whose move it cuts to 0.1.
        body(1, OwnerCollision.OWNER_LAYER, 0, at(0, 2.2f, -1.4f), box(1, 0.6f, 2));
        assertArrayEquals(new double[] {0, GRAVITY, -0.2}, tick(owner(0, 0, 0), true, 0, GRAVITY, -0.3), CLOSE);
    }

    @Test
    void aStepDoesNotClimbASteepFace() {
        // The steep face test's box, larger: raised, the box goes farther before the face, and coming down it meets the face.
        float cos = (float) Math.cos(Math.toRadians(30));
        body(0, OwnerCollision.OWNER_LAYER, 0, new float[] {1, 0, 0, 0, cos, -0.5f, 0, 0.5f, cos, 0, 0, 0}, box(4, 4, 4));
        double[] box = owner(0, 0, 3);
        for (int i = 0; i < 20; i++) {
            moveBy(box, tick(box, true, 0, 0, -0.2));
        }
        assertEquals(0, box[1], CLOSE, "the feet stay where they were");
        assertEquals(2 / cos, box[2], CLOSE);
    }

    @Test
    void feetOnASliverOfATopStayOnIt() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.4f, 0), box(1, 0.8f, 1));
        // The box is 0.02 over the top's far edge, less than the fall sinks it, so the shortest way out of the top is off the edge.
        assertArrayEquals(new double[] {0, 0, 0}, tick(owner(0, 0.8, -0.78), true, 0, GRAVITY, 0), CLOSE);
    }

    @Test
    void theEdgeCheckFindsTheBodyUnderTheFeet() {
        body(0, OwnerCollision.OWNER_LAYER, 0, at(0, 0.4f, 0), box(1, 0.8f, 1));
        collision.update(objects);
        assertTrue(collision.overlaps(underFeet(0, 0.8, 0)), "resting in its top");
        // The step's far face is at z -0.5, and the box is 0.6 deep.
        assertTrue(collision.overlaps(underFeet(0, 0.8, -0.75)), "over its edge by 0.05");
        assertFalse(collision.overlaps(underFeet(0, 0.8, -0.8)), "off its edge, touching it");
        assertFalse(collision.overlaps(underFeet(0.8, 0, 0)), "beside it, against its side");
        assertFalse(collision.overlaps(underFeet(0, 1.5, 0)), "more than the step height above it");
    }

    @Test
    void theEdgeCheckSkipsAnAreaAndAFreedBody() {
        // The Bridge sends no body for an Area3D, only an object for what it draws.
        objects.apply(new GameObject(0, -1, true, new int[0]));
        place(0, at(0, 0.4f, 0));
        body(1, OwnerCollision.OWNER_LAYER, 0, at(0, 0.4f, 0), box(1, 0.8f, 1));
        objects.apply(new Free(GameMessages.FREE_OBJECT, 1));
        collision.update(objects);
        assertFalse(collision.overlaps(underFeet(0, 0.8, 0)));
    }

    @Test
    void aWarmTickAllocatesNothing() {
        body(0, OwnerCollision.OWNER_LAYER, 0, NOT_MOVED, new BodyShape(GameMessages.SHAPE_TRIANGLES, NOT_MOVED, floor(4)));
        body(1, OwnerCollision.OWNER_LAYER, GameMessages.MOVING_RIGID_BODY, at(3.5f, 0.5f, 3.5f),
                new BodyShape(GameMessages.SHAPE_SPHERE, NOT_MOVED, new float[] {0.5f}));
        body(2, OwnerCollision.OWNER_LAYER, 0, at(3, 0, 1), box(1, 1, 1),
                new BodyShape(GameMessages.SHAPE_CAPSULE, at(0, 1, 0), new float[] {0.3f, 1}),
                new BodyShape(GameMessages.SHAPE_CYLINDER, at(0, 2, 0), new float[] {0.3f, 1}),
                new BodyShape(GameMessages.SHAPE_HULL, at(0, 3, 0), new float[] {0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1}));
        body(3, OwnerCollision.OWNER_LAYER, 0, NOT_MOVED, new BodyShape(GameMessages.SHAPE_PLANE, NOT_MOVED, new float[] {0, 1, 0, 0}));
        // The triangle floor rises and drops, so the box walks into its edge, steps onto it and rides it.
        float[] platform = at(1, 0, 1);
        double[] start = owner(0.5, 0, 0.5);
        double[] box = start.clone();
        double[] move = new double[3];
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        // When the JIT has compiled the collision code and so dropped its short-lived objects depends on the machine, so the first
        // window only warms it up, and the test takes the window of 300 ticks that allocated least. A tick that allocates fails it.
        long fewest = Long.MAX_VALUE;
        int pushedAside = 0;
        for (int window = 0; window < 20 && fewest > 0; window++) {
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int i = window * 300; i < (window + 1) * 300; i++) {
                platform[10] = (i % 40) * 0.01f;
                objects.applyTransform(0, platform, 0, 0);
                collision.update(objects);
                // Round a circle 3 blocks wide, through the bodies. Each lap starts again from the same spot, because the box stuck in
                // a corner shifts the rest of its lap away from them.
                int step = i % 63;
                if (step == 0) {
                    System.arraycopy(start, 0, box, 0, 6);
                }
                move[0] = Math.cos(step * 0.1) * 0.3;
                move[1] = GRAVITY;
                move[2] = Math.sin(step * 0.1) * 0.3;
                double x = move[0];
                double z = move[2];
                // As Minecraft's edge check asks while the Owner sneaks.
                collision.overlaps(box);
                collision.adjust(box, move, true, STEP);
                if (window > 0 && (move[0] != x || move[2] != z)) {
                    pushedAside++;
                }
                moveBy(box, move);
            }
            if (window > 0) {
                fewest = Math.min(fewest, threads.getCurrentThreadAllocatedBytes() - before);
            }
        }
        assertEquals(0, fewest, "the fewest bytes a window of 300 warm ticks allocated");
        assertTrue(pushedAside > 10, "the box met the bodies, not only the floor: " + pushedAside);
    }

    /** Takes the bodies as they are, then moves the box in the air by x, y, z, and gives what is left of the move. */
    private double[] tick(double[] box, double x, double y, double z) {
        return tick(box, false, x, y, z);
    }

    private double[] tick(double[] box, boolean onGround, double x, double y, double z) {
        collision.update(objects);
        double[] move = {x, y, z};
        collision.adjust(box, move, onGround, STEP);
        return move;
    }

    private void body(int id, int mask, int flags, float[] transform, BodyShape... shapes) {
        objects.apply(new Body(id, mask, flags, shapes));
        place(id, transform);
    }

    private void place(int id, float[] transform) {
        objects.applyTransform(id, transform, 0, 0);
    }

    private static BodyShape box(float x, float y, float z) {
        return new BodyShape(GameMessages.SHAPE_BOX, NOT_MOVED, new float[] {x, y, z});
    }

    private static float[] at(float x, float y, float z) {
        return new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1, x, y, z};
    }

    /** The Owner's box, 0.6 by 1.8 by 0.6, its feet at x, y, z. */
    private static double[] owner(double x, double y, double z) {
        return new double[] {x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3};
    }

    /** The box Minecraft's edge check tests for the Owner's feet at x, y, z: their square, from the step height below up to them. */
    private static double[] underFeet(double x, double y, double z) {
        return new double[] {x - 0.3, y - STEP - 1e-5, z - 0.3, x + 0.3, y, z + 0.3};
    }

    private static void moveBy(double[] box, double[] move) {
        for (int i = 0; i < 6; i++) {
            box[i] += move[i % 3];
        }
    }

    /** A level floor at y 0 from 0, 0 to size, size, two triangles a block. */
    private static float[] floor(int size) {
        float[] vertices = new float[size * size * 18];
        int at = 0;
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                float[] quad = {x, 0, z, x, 0, z + 1, x + 1, 0, z, x + 1, 0, z, x, 0, z + 1, x + 1, 0, z + 1};
                System.arraycopy(quad, 0, vertices, at, 18);
                at += 18;
            }
        }
        return vertices;
    }
}
