package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The game's forward, -Z, follows the Owner's facing, and its origin is the block the Owner stands in. */
class PlacementTest {

    @Test
    void theGamesForwardMapsToEachFacing() {
        // Minecraft's yaw: 0 faces south (+Z), 90 west (-X), 180 north (-Z), 270 east (+X).
        assertForward(0f, 0, 0, 1);
        assertForward(90f, -1, 0, 0);
        assertForward(180f, 0, 0, -1);
        assertForward(270f, 1, 0, 0);
        // Rounded to the nearest quarter turn, and a negative yaw is the same facing.
        assertForward(-90f, 1, 0, 0);
        assertForward(-170f, 0, 0, -1);
        assertForward(44f, 0, 0, 1);
    }

    @Test
    void theOriginIsTheBlockTheOwnerStandsIn() {
        double[] point = {0, 0, 0};
        new Placement(-0.5, 64.9, -10.2, 180f).toWorld(point);
        assertArrayEquals(new double[] {-1, 64, -11}, point);
    }

    @Test
    void aheadPutsTheOriginUnderTheSpotAheadAndFacesThatWay() {
        double[] point = {0, 0, 0};
        Placement north = Placement.ahead(0.5, 64.9, 0.5, 180, 2);
        north.toWorld(point);
        assertArrayEquals(new double[] {0, 64, -2}, point);
        assertEquals(2, north.turns());
        point = new double[] {0, 0, 0};
        Placement east = Placement.ahead(0.5, 64.9, 0.5, 270, 2);
        east.toWorld(point);
        assertArrayEquals(new double[] {2, 64, 0}, point);
        assertEquals(3, east.turns());
        // 50 degrees past north, the spot is 1.53 east and 1.29 north of the eyes, and the facing rounds to east.
        point = new double[] {0, 0, 0};
        Placement between = Placement.ahead(0.5, 64.9, 0.5, 230, 2);
        between.toWorld(point);
        assertArrayEquals(new double[] {2, 64, -1}, point);
        assertEquals(3, between.turns());
    }

    @Test
    void aPlacementMovedRightKeepsItsFacingAndItsBlocksOnWholeCells() {
        // The Owner's right facing south, west, north and east.
        double[][] rights = {{-1, 0, 0}, {0, 0, -1}, {1, 0, 0}, {0, 0, 1}};
        for (int turns = 0; turns < 4; turns++) {
            Placement placement = new Placement(-3.7, 64, 12.2, turns * 90f);
            Placement moved = placement.movedRight(16);
            assertEquals(turns, moved.turns());
            double[] expected = {0, 0, 0};
            placement.toWorld(expected);
            for (int i = 0; i < 3; i++) {
                expected[i] += 16 * rights[turns][i];
            }
            double[] origin = {0, 0, 0};
            moved.toWorld(origin);
            assertArrayEquals(expected, origin, "facing " + turns);
            int[] cell = new int[3];
            int[] movedCell = new int[3];
            placement.blockToGame(-5, 62, 20, cell, 0);
            moved.blockToGame(-5, 62, 20, movedCell, 0);
            assertArrayEquals(new int[] {cell[0] - 16, cell[1], cell[2]}, movedCell, "facing " + turns);
        }
    }

    @Test
    void aDirectionTurnsAsTheDifferenceOfTwoPointsDoes() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(3.7, -5.2, 8.1, yaw);
            double[] from = {0.5, 1, 2};
            double[] to = {1.5, 0.75, -1};
            placement.toGame(from);
            placement.toGame(to);
            double[] direction = {1, -0.25, -3};
            placement.turnToGame(direction);
            assertArrayEquals(new double[] {to[0] - from[0], to[1] - from[1], to[2] - from[2]}, direction, 1e-12);
            placement.turnToWorld(direction);
            assertArrayEquals(new double[] {1, -0.25, -3}, direction, 1e-12);
        }
    }

    @Test
    void aRoundTripReturnsTheSamePoint() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(3.7, -5.2, 8.1, yaw);
            double[] point = {1.25, -2.5, 3.75};
            placement.toWorld(point);
            placement.toGame(point);
            assertArrayEquals(new double[] {1.25, -2.5, 3.75}, point, 1e-12);
        }
    }

    @Test
    void aBoxStaysAxisAligned() {
        // Facing west, the game's +X is the world's -Z and its +Z the world's +X, so each corner maps to a mix of the two.
        double[] box = {1, 2, 3, 4, 5, 6};
        new Placement(10, 20, 30, 90f).boxToWorld(box);
        assertArrayEquals(new double[] {10 + 3, 22, 30 - 4, 10 + 6, 25, 30 - 1}, box);
    }

    @Test
    void aWorldBoxTurnsIntoTheGameAndBack() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(3.7, -5.2, 8.1, yaw);
            double[] box = {1.2, -6, 9.5, 1.8, -4.2, 10.1};
            placement.boxToGame(box);
            placement.boxToWorld(box);
            assertArrayEquals(new double[] {1.2, -6, 9.5, 1.8, -4.2, 10.1}, box, 1e-12, "yaw " + yaw);
        }
    }

    @Test
    void aBlockAndItsShapeMapOntoItsCell() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(-3.7, 64, 12.2, yaw);
            int[] cell = new int[3];
            placement.blockToGame(-5, 62, 20, cell, 0);
            // Not symmetric on any axis, so a wrong turn shows.
            double[] shape = {0, 0, 0, 0.25, 0.5, 0.75};
            placement.turnInBlock(shape);
            double[] box = {cell[0] + shape[0], cell[1] + shape[1], cell[2] + shape[2], cell[0] + shape[3], cell[1] + shape[4],
                cell[2] + shape[5]};
            placement.boxToWorld(box);
            assertArrayEquals(new double[] {-5, 62, 20, -4.75, 62.5, 20.75}, box, 1e-12, "yaw " + yaw);
        }
    }

    @Test
    void theMatrixMapsLikeThePoints() {
        Placement placement = new Placement(10, 20, 30, 270f);
        float[] m = new float[16];
        placement.gameToWorld(m);
        double[] point = {1, 2, 3};
        placement.toWorld(point);
        assertEquals(point[0], m[0] * 1 + m[4] * 2 + m[8] * 3 + m[12], 1e-6);
        assertEquals(point[1], m[1] * 1 + m[5] * 2 + m[9] * 3 + m[13], 1e-6);
        assertEquals(point[2], m[2] * 1 + m[6] * 2 + m[10] * 3 + m[14], 1e-6);
    }

    private static void assertForward(float yaw, double x, double y, double z) {
        double[] forward = {0, 0, -1};
        new Placement(0, 0, 0, yaw).toWorld(forward);
        assertArrayEquals(new double[] {x, y, z}, forward, 1e-12, "yaw " + yaw);
    }
}
