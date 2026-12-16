package io.github.nimsolated.gdinmc.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The box against one triangle by separating axes, and the grid that finds the triangles near a box. */
class TriangleGridTest {

    private static final double[] HALF = PenetrationTest.HALF;
    /** A level triangle at y 0, wound up. */
    private static final double[] LEVEL = {-1, 0, -1, -1, 0, 1, 1, 0, -1};

    private final double[] out = new double[4];

    @Test
    void aLevelTriangleFromAboveAndBelow() {
        assertEquals(TriangleGrid.APART, TriangleGrid.boxAgainstTriangle(new double[] {0, 1, 0}, HALF, LEVEL, out));
        assertEquals(TriangleGrid.APART, TriangleGrid.boxAgainstTriangle(new double[] {0, 0.9, 0}, HALF, LEVEL, out), "touching");
        assertEquals(TriangleGrid.ALONG_THE_NORMAL, TriangleGrid.boxAgainstTriangle(new double[] {-0.5, 0.8, -0.5}, HALF, LEVEL, out));
        assertArrayEquals(new double[] {0, 1, 0, 0.1}, out, 1e-12);
        // A triangle has two sides: from below, the box goes down.
        assertEquals(TriangleGrid.ALONG_THE_NORMAL, TriangleGrid.boxAgainstTriangle(new double[] {-0.5, -0.8, -0.5}, HALF, LEVEL, out));
        assertArrayEquals(new double[] {0, -1, 0, 0.1}, out, 1e-12);
    }

    @Test
    void aBoxPastATrianglesEdgeGoesOutSideways() {
        // The box's corner reaches 0.05 past the long edge x + z = 0, and sinks 0.5 below the triangle's level.
        double reach = 0.3 * 2 / Math.sqrt(2);
        double centre = (0.05 - reach) / Math.sqrt(2) * -1;
        double[] c = {centre, 0.4, centre};
        assertEquals(TriangleGrid.ALONG_ANOTHER_AXIS, TriangleGrid.boxAgainstTriangle(c, HALF, LEVEL, out));
        assertArrayEquals(new double[] {Math.sqrt(0.5), 0, Math.sqrt(0.5), 0.05}, out, 1e-9);
    }

    @Test
    void theGridFindsEachNearTriangleOnce() {
        // A 40 by 40 floor of two triangles a block, so each triangle lies in one cell or touches its neighbours.
        int size = 40;
        float[] vertices = new float[size * size * 18];
        int at = 0;
        for (int x = 0; x < size; x++) {
            for (int z = 0; z < size; z++) {
                float[] quad = {x, 0, z, x, 0, z + 1, x + 1, 0, z, x + 1, 0, z, x, 0, z + 1, x + 1, 0, z + 1};
                System.arraycopy(quad, 0, vertices, at, 18);
                at += 18;
            }
        }
        TriangleGrid grid = new TriangleGrid(vertices);
        assertEquals(size * size * 2, grid.triangleCount());

        int count = grid.query(10.2, -0.5, 10.2, 10.8, 1.3, 10.8);
        Set<Integer> found = new HashSet<>();
        for (int i = 0; i < count; i++) {
            found.add(grid.found(i));
        }
        assertEquals(count, found.size(), "each once");
        // The two triangles of block 10, 10 are among the few found.
        int block = (10 * size + 10) * 2;
        assertEquals(true, found.contains(block) && found.contains(block + 1));
        assertEquals(true, count <= 18, "only those near, not " + count);

        assertEquals(0, grid.query(50, 0, 50, 51, 1, 51), "a box past the floor finds none");
        assertEquals(0, grid.query(10, 0.5, 10, 11, 1, 11), "a box above the floor finds none");
    }
}
