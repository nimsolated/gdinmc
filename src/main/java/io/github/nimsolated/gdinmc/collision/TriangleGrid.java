package io.github.nimsolated.gdinmc.collision;

import java.util.Arrays;

/**
 * A concave shape's triangles in its own space, with a uniform grid over them, so the Owner's box is tested only against the
 * triangles near it. Built once per shape; a query allocates nothing. {@link #boxAgainstTriangle} is the box against one triangle,
 * by separating axes.
 */
public final class TriangleGrid {

    /** {@link #boxAgainstTriangle}'s answers. */
    static final int APART = 0;
    static final int ALONG_THE_NORMAL = 1;
    static final int ALONG_ANOTHER_AXIS = 2;

    /** shortcut: a grid stops at this many cells, so a huge mesh puts many triangles in a cell; use a tree if a big level shows it. */
    private static final int MAX_CELLS = 1 << 18;
    private static final double SMALLEST_CELL = 1;

    private final float[] vertices;
    private final double[] bounds = new double[6];
    private final double cell;
    private final int columnsX;
    private final int columnsY;
    private final int columnsZ;
    /** Per cell, where its triangles start in {@link #cellTriangles}, then one past the last cell. */
    private final int[] cellStart;
    private final int[] cellTriangles;
    /** Per triangle, the query that last found it, so a triangle in several cells is found once. */
    private final int[] seen;
    private final int[] found;
    private int queries;

    /** {@code vertices} holds 9 values per triangle, x, y, z of each corner. */
    public TriangleGrid(float[] vertices) {
        this.vertices = vertices;
        int triangles = vertices.length / 9;
        bounds[0] = bounds[1] = bounds[2] = Double.POSITIVE_INFINITY;
        bounds[3] = bounds[4] = bounds[5] = Double.NEGATIVE_INFINITY;
        for (int at = 0; at < triangles * 9; at++) {
            bounds[at % 3] = Math.min(bounds[at % 3], vertices[at]);
            bounds[3 + at % 3] = Math.max(bounds[3 + at % 3], vertices[at]);
        }
        if (triangles == 0) {
            Arrays.fill(bounds, 0);
        }
        double size = SMALLEST_CELL;
        while (columns(0, size) * columns(1, size) * columns(2, size) > MAX_CELLS) {
            size *= 2;
        }
        cell = size;
        columnsX = (int) columns(0, size);
        columnsY = (int) columns(1, size);
        columnsZ = (int) columns(2, size);
        cellStart = new int[columnsX * columnsY * columnsZ + 1];
        int[] range = new int[6];
        // Counts each cell's triangles at cellStart[c + 1], so the running sum leaves there the end of cell c.
        for (int t = 0; t < triangles; t++) {
            cells(t, range);
            for (int x = range[0]; x <= range[3]; x++) {
                for (int y = range[1]; y <= range[4]; y++) {
                    for (int z = range[2]; z <= range[5]; z++) {
                        cellStart[(x * columnsY + y) * columnsZ + z + 1]++;
                    }
                }
            }
        }
        for (int c = 1; c < cellStart.length; c++) {
            cellStart[c] += cellStart[c - 1];
        }
        cellTriangles = new int[cellStart[cellStart.length - 1]];
        // Fills each cell from its end down, which walks cellStart[c + 1] back to cell c's start; then shifts it to cellStart[c].
        for (int t = 0; t < triangles; t++) {
            cells(t, range);
            for (int x = range[0]; x <= range[3]; x++) {
                for (int y = range[1]; y <= range[4]; y++) {
                    for (int z = range[2]; z <= range[5]; z++) {
                        cellTriangles[--cellStart[(x * columnsY + y) * columnsZ + z + 1]] = t;
                    }
                }
            }
        }
        System.arraycopy(cellStart, 1, cellStart, 0, cellStart.length - 1);
        cellStart[cellStart.length - 1] = cellTriangles.length;
        seen = new int[triangles];
        found = new int[triangles];
    }

    public int triangleCount() {
        return vertices.length / 9;
    }

    /** The corner values, 9 per triangle, in the shape's own space. */
    float[] vertices() {
        return vertices;
    }

    /** The triangles' box in the shape's own space, min x, y, z then max x, y, z. */
    double[] bounds() {
        return bounds;
    }

    /**
     * Finds each triangle in a cell the box min x, y, z to max x, y, z touches, once, and returns how many; {@link #found} lists them.
     */
    public int query(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (++queries == Integer.MAX_VALUE) {
            Arrays.fill(seen, 0);
            queries = 1;
        }
        int x0 = column(minX, 0, columnsX);
        int y0 = column(minY, 1, columnsY);
        int z0 = column(minZ, 2, columnsZ);
        int x1 = column(maxX, 0, columnsX);
        int y1 = column(maxY, 1, columnsY);
        int z1 = column(maxZ, 2, columnsZ);
        if (maxX < bounds[0] || maxY < bounds[1] || maxZ < bounds[2] || minX > bounds[3] || minY > bounds[4] || minZ > bounds[5]) {
            return 0;
        }
        int count = 0;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    int c = (x * columnsY + y) * columnsZ + z;
                    for (int i = cellStart[c]; i < cellStart[c + 1]; i++) {
                        int t = cellTriangles[i];
                        if (seen[t] != queries) {
                            seen[t] = queries;
                            found[count++] = t;
                        }
                    }
                }
            }
        }
        return count;
    }

    /** Triangle {@code i} of the last {@link #query}. */
    public int found(int i) {
        return found[i];
    }

    private long columns(int axis, double size) {
        return Math.max(1, (long) Math.ceil((bounds[3 + axis] - bounds[axis]) / size));
    }

    private int column(double value, int axis, int columns) {
        return (int) Math.clamp(Math.floor((value - bounds[axis]) / cell), 0, columns - 1);
    }

    /** The cells triangle {@code t}'s box touches, min x, y, z then max x, y, z, into {@code range}. */
    private void cells(int t, int[] range) {
        for (int axis = 0; axis < 3; axis++) {
            int at = t * 9 + axis;
            double min = Math.min(vertices[at], Math.min(vertices[at + 3], vertices[at + 6]));
            double max = Math.max(vertices[at], Math.max(vertices[at + 3], vertices[at + 6]));
            int columns = axis == 0 ? columnsX : axis == 1 ? columnsY : columnsZ;
            range[axis] = column(min, axis, columns);
            range[3 + axis] = column(max, axis, columns);
        }
    }

    /**
     * The box at centre {@code c} with half size {@code h} against the triangle whose corners are {@code t}'s 9 values, all in one
     * space, by the 13 separating axes: the box's 3, the triangle's normal, and each triangle edge across each box axis. Touching
     * is apart. Otherwise {@code out} gets the unit direction that moves the box out the shortest way, then that distance, and the
     * answer tells whether that way is along the triangle's normal. A triangle has no inside, so either side of it pushes.
     */
    static int boxAgainstTriangle(double[] c, double[] h, double[] t, double[] out) {
        double ax = t[0] - c[0];
        double ay = t[1] - c[1];
        double az = t[2] - c[2];
        double bx = t[3] - c[0];
        double by = t[4] - c[1];
        double bz = t[5] - c[2];
        double cx = t[6] - c[0];
        double cy = t[7] - c[1];
        double cz = t[8] - c[2];
        double e0x = bx - ax;
        double e0y = by - ay;
        double e0z = bz - az;
        double e1x = cx - bx;
        double e1y = cy - by;
        double e1z = cz - bz;
        double e2x = ax - cx;
        double e2y = ay - cy;
        double e2z = az - cz;
        out[3] = Double.POSITIVE_INFINITY;
        // The normal first, so another axis takes over only when it is shorter, not when it is the same axis.
        if (!axis(e0y * -e2z - e0z * -e2y, e0z * -e2x - e0x * -e2z, e0x * -e2y - e0y * -e2x, ax, ay, az, bx, by, bz, cx, cy, cz, h, out)) {
            return APART;
        }
        double alongTheNormal = out[3];
        for (int axis = 0; axis < 3; axis++) {
            if (!axis(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0, ax, ay, az, bx, by, bz, cx, cy, cz, h, out)) {
                return APART;
            }
        }
        // Each edge across each box axis: e x X = (0, ez, -ey), e x Y = (-ez, 0, ex), e x Z = (ey, -ex, 0).
        for (int edge = 0; edge < 3; edge++) {
            double ex = edge == 0 ? e0x : edge == 1 ? e1x : e2x;
            double ey = edge == 0 ? e0y : edge == 1 ? e1y : e2y;
            double ez = edge == 0 ? e0z : edge == 1 ? e1z : e2z;
            if (!axis(0, ez, -ey, ax, ay, az, bx, by, bz, cx, cy, cz, h, out)
                    || !axis(-ez, 0, ex, ax, ay, az, bx, by, bz, cx, cy, cz, h, out)
                    || !axis(ey, -ex, 0, ax, ay, az, bx, by, bz, cx, cy, cz, h, out)) {
                return APART;
            }
        }
        return out[3] < alongTheNormal ? ALONG_ANOTHER_AXIS : ALONG_THE_NORMAL;
    }

    /**
     * Projects the triangle a, b, c (relative to the box's centre) and the box onto the axis n. False when they do not overlap past
     * {@link Penetration#TOUCHING}; otherwise, when this axis needs a shorter move than {@code out}'s, writes it there.
     */
    private static boolean axis(double nx, double ny, double nz, double ax, double ay, double az, double bx, double by, double bz,
            double cx, double cy, double cz, double[] h, double[] out) {
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        // An edge parallel to the box axis gives no axis.
        if (length < 1e-12) {
            return true;
        }
        nx /= length;
        ny /= length;
        nz /= length;
        double pa = ax * nx + ay * ny + az * nz;
        double pb = bx * nx + by * ny + bz * nz;
        double pc = cx * nx + cy * ny + cz * nz;
        double min = Math.min(pa, Math.min(pb, pc));
        double max = Math.max(pa, Math.max(pb, pc));
        double r = h[0] * Math.abs(nx) + h[1] * Math.abs(ny) + h[2] * Math.abs(nz);
        // Moving the box along +n by max + r puts it past the triangle's far side; along -n by r - min, past its near side.
        double up = max + r;
        double down = r - min;
        if (up <= Penetration.TOUCHING || down <= Penetration.TOUCHING) {
            return false;
        }
        // Shorter by more than rounding, so an axis that is the normal again does not take over from it.
        if (Math.min(up, down) < out[3] - 1e-12) {
            double sign = up < down ? 1 : -1;
            out[0] = nx * sign;
            out[1] = ny * sign;
            out[2] = nz * sign;
            out[3] = Math.min(up, down);
        }
        return true;
    }
}
