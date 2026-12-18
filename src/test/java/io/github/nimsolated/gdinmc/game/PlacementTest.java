package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import org.junit.jupiter.api.Test;

/**
 * The game's forward, -Z, follows the Owner's facing, its origin is the Editor Monitor's centre wherever that is in its block, and
 * Minecraft's blocks map onto whole cells that cover the same space.
 */
class PlacementTest {

    /** A fraction of a block from a whole number on every axis. */
    private static final double X = -3.7;
    private static final double Y = 64.38;
    private static final double Z = 12.2;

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
    void theOriginKeepsItsFractions() {
        double[] point = {0, 0, 0};
        new Placement(-0.5, 64.9, -10.2, 180f).toWorld(point);
        assertArrayEquals(new double[] {-0.5, 64.9, -10.2}, point);
    }

    @Test
    void aheadPutsTheOriginAtTheCentreOfThePanelFloatingThereAndFacesThatWay() {
        // Each quarter turn, and 50 degrees past north, which rounds to east.
        double[] yaws = {0, 90, 180, 270, 230};
        int[] turns = {0, 1, 2, 3, 3};
        for (int i = 0; i < yaws.length; i++) {
            Placement placement = Placement.ahead(0.3, 66.52, -7.9, yaws[i], 2);
            MonitorPanel panel = MonitorPanel.floating(0.3, 66.52, -7.9, yaws[i], 2, 2.5, 9.0 / 16);
            double[] origin = {0, 0, 0};
            placement.toWorld(origin);
            assertArrayEquals(new double[] {panel.centreX(), panel.centreY(), panel.centreZ()}, origin, "yaw " + yaws[i]);
            assertEquals(turns[i], placement.turns(), "yaw " + yaws[i]);
        }
        // Facing north, 2 blocks ahead of the eyes and level with them.
        double[] north = {0, 0, 0};
        Placement.ahead(0.5, 66.52, 0.5, 180, 2).toWorld(north);
        assertArrayEquals(new double[] {0.5, 66.52, -1.5}, north, 1e-12);
    }

    @Test
    void aPlacementMovedRightKeepsItsFacingItsFractionsAndItsBlocksOnWholeCells() {
        // The Owner's right facing south, west, north and east.
        double[][] rights = {{-1, 0, 0}, {0, 0, -1}, {1, 0, 0}, {0, 0, 1}};
        for (int turns = 0; turns < 4; turns++) {
            Placement placement = new Placement(X, Y, Z, turns * 90f);
            Placement moved = placement.movedRight(16);
            assertEquals(turns, moved.turns());
            double[] expected = {0, 0, 0};
            placement.toWorld(expected);
            for (int i = 0; i < 3; i++) {
                expected[i] += 16 * rights[turns][i];
            }
            double[] origin = {0, 0, 0};
            moved.toWorld(origin);
            assertArrayEquals(expected, origin, 1e-12, "facing " + turns);
            assertArrayEquals(placement.cellOrigin(), moved.cellOrigin(), 1e-12, "facing " + turns);
            int[] cell = new int[3];
            int[] movedCell = new int[3];
            placement.blockToCell(-5, 62, 20, cell, 0);
            moved.blockToCell(-5, 62, 20, movedCell, 0);
            assertArrayEquals(new int[] {cell[0] - 16, cell[1], cell[2]}, movedCell, "facing " + turns);
        }
    }

    @Test
    void aDirectionTurnsAsTheDifferenceOfTwoPointsDoes() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(X, Y, Z, yaw);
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
    void aPointRoundTripsBothWays() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(X, Y, Z, yaw);
            double[] point = {1.25, -2.5, 3.75};
            placement.toWorld(point);
            placement.toGame(point);
            assertArrayEquals(new double[] {1.25, -2.5, 3.75}, point, 1e-12, "yaw " + yaw);
            double[] world = {10.3, 70.9, -4.4};
            placement.toGame(world);
            placement.toWorld(world);
            assertArrayEquals(new double[] {10.3, 70.9, -4.4}, world, 1e-12, "yaw " + yaw);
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
            Placement placement = new Placement(X, Y, Z, yaw);
            double[] box = {1.2, -6, 9.5, 1.8, -4.2, 10.1};
            placement.boxToGame(box);
            placement.boxToWorld(box);
            assertArrayEquals(new double[] {1.2, -6, 9.5, 1.8, -4.2, 10.1}, box, 1e-12, "yaw " + yaw);
        }
    }

    @Test
    void aBlockAndItsShapeMapOntoTheCellThatCoversTheSameSpace() {
        for (float yaw = 0; yaw < 360; yaw += 90) {
            Placement placement = new Placement(X, Y, Z, yaw);
            double[] cellOrigin = placement.cellOrigin();
            for (double axis : cellOrigin) {
                assertTrue(axis > -1 && axis < 1, "yaw " + yaw);
            }
            int[] cell = new int[3];
            placement.blockToCell(-5, 62, 20, cell, 0);
            // Not symmetric on any axis, so a wrong turn shows.
            double[] shape = {0, 0, 0, 0.25, 0.5, 0.75};
            placement.turnInBlock(shape);
            // Where the game puts the shape: in its cell, which sits at the cell origin.
            double[] box = new double[6];
            for (int i = 0; i < 6; i++) {
                box[i] = cellOrigin[i % 3] + cell[i % 3] + shape[i];
            }
            placement.boxToWorld(box);
            assertArrayEquals(new double[] {-5, 62, 20, -4.75, 62.5, 20.75}, box, 1e-12, "yaw " + yaw);
            double[] cells = {cell[0], cell[1], cell[2], cell[0] + 1, cell[1] + 1, cell[2] + 1};
            placement.cellsToWorld(cells);
            assertArrayEquals(new double[] {-5, 62, 20, -4, 63, 21}, cells, "yaw " + yaw);
        }
    }

    @Test
    void theMatrixMapsLikeThePoints() {
        Placement placement = new Placement(10.25, 20.5, 30.75, 270f);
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
