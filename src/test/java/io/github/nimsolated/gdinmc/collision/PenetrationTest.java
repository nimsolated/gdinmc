package io.github.nimsolated.gdinmc.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.game.GameMessages;
import org.junit.jupiter.api.Test;

/** The Owner's box against each convex shape: apart, touching, and overlapping by a known depth along a known normal. */
class PenetrationTest {

    /** The Owner's box, 0.6 by 1.8 by 0.6. */
    static final double[] HALF = {0.3, 0.9, 0.3};
    private static final double DEPTH = 0.1;
    private static final double CLOSE = 1e-5;

    private final Penetration penetration = new Penetration();

    @Test
    void aBox() {
        Shapes.Convex box = shape(GameMessages.SHAPE_BOX, at(0, 0, 0), 1, 1, 1);
        assertFromAbove(box, 0.5);
    }

    @Test
    void aSphere() {
        assertFromAbove(shape(GameMessages.SHAPE_SPHERE, at(0, 0, 0), 0.5f), 0.5);
    }

    @Test
    void aCapsuleWhoseHeightHoldsItsCaps() {
        assertFromAbove(shape(GameMessages.SHAPE_CAPSULE, at(0, 0, 0), 0.25f, 1), 0.5);
    }

    @Test
    void aCylinderFromTheSide() {
        Shapes.Convex cylinder = shape(GameMessages.SHAPE_CYLINDER, at(0, 0, 0), 0.5f, 1);
        assertFalse(penetration.boxAgainst(new double[] {0.9, 0, 0}, HALF, cylinder), "apart");
        assertFalse(penetration.boxAgainst(new double[] {0.8, 0, 0}, HALF, cylinder), "touching");
        assertOverlap(cylinder, new double[] {0.8 - DEPTH, 0, 0}, new double[] {1, 0, 0}, DEPTH);
    }

    @Test
    void aHullAndItsApex() {
        Shapes.Convex pyramid = shape(GameMessages.SHAPE_HULL, at(0, 0, 0), -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f,
                0.5f, -0.5f, -0.5f, 0.5f, 0, 0.5f, 0);
        assertFromAbove(pyramid, 0.5);
    }

    @Test
    void aBoxTurnedOnItsEdge() {
        // A quarter of a quarter turn about Z puts an edge on top, at the half diagonal.
        double c = Math.cos(Math.PI / 4);
        double[] turned = {c, c, 0, -c, c, 0, 0, 0, 1, 0, 0, 0};
        assertFromAbove(shape(GameMessages.SHAPE_BOX, turned, 1, 1, 1), Math.sqrt(0.5));
    }

    @Test
    void aSteepFaceGivesItsOwnNormal() {
        // The sample's tilted box: turned 30 degrees about X, so its +Z face looks up and toward +Z.
        double[] tilted = {1, 0, 0, 0, Math.cos(Math.toRadians(30)), -0.5, 0, 0.5, Math.cos(Math.toRadians(30)), 0, 0, 0};
        Shapes.Convex box = shape(GameMessages.SHAPE_BOX, tilted, 1, 1, 1);
        double[] normal = {0, 0.5, Math.cos(Math.toRadians(30))};
        // The box's lower front edge, at y 0.25 and z f, sinks DEPTH into the face whose plane is normal . p = 0.5.
        double front = (0.5 - DEPTH - 0.5 * 0.25) / normal[2];
        assertOverlap(box, new double[] {0, 0.25 + HALF[1], front + HALF[2]}, normal, DEPTH);
    }

    @Test
    void aScaledTransformScalesTheShape() {
        double[] tall = {1, 0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0};
        assertFromAbove(shape(GameMessages.SHAPE_SPHERE, tall, 0.5f), 1);
    }

    @Test
    void aDeepOverlapWithAWideFloorGoesOutTheTop() {
        Shapes.Convex floor = shape(GameMessages.SHAPE_BOX, at(0, -0.5, 0), 10, 1, 10);
        assertOverlap(floor, new double[] {0, 0.9 - 0.3, 0}, new double[] {0, 1, 0}, 0.3);
    }

    /** Apart, touching, then sunk DEPTH into a shape whose top is at {@code top}, straight above its middle. */
    private void assertFromAbove(Shapes.Convex shape, double top) {
        assertFalse(penetration.boxAgainst(new double[] {0, top + HALF[1] + 0.1, 0}, HALF, shape), "apart");
        assertFalse(penetration.boxAgainst(new double[] {0, top + HALF[1], 0}, HALF, shape), "touching");
        assertOverlap(shape, new double[] {0, top + HALF[1] - DEPTH, 0}, new double[] {0, 1, 0}, DEPTH);
    }

    private void assertOverlap(Shapes.Convex shape, double[] centre, double[] normal, double depth) {
        assertTrue(penetration.boxAgainst(centre, HALF, shape), "overlapping");
        assertEquals(depth, penetration.depth, CLOSE);
        assertArrayEquals(normal, penetration.normal, CLOSE);
    }

    static Shapes.Convex shape(int type, double[] transform, float... values) {
        Shapes.Convex shape = new Shapes.Convex(type, values);
        System.arraycopy(transform, 0, shape.place, 0, 12);
        return shape;
    }

    static double[] at(double x, double y, double z) {
        return new double[] {1, 0, 0, 0, 1, 0, 0, 0, 1, x, y, z};
    }
}
