package io.github.nimsolated.gdinmc.collision;

/**
 * How far the Owner's box sinks into a convex shape, and which way it gets out. Both work on the shapes' Minkowski difference, the
 * shape minus the box, through support functions alone, so one algorithm serves every convex shape: GJK looks for a tetrahedron of
 * the difference around the origin, which proves an overlap, and EPA grows it to the face nearest the origin, whose normal and
 * distance are the way out and the depth. Every work array is allocated once, so a check allocates nothing.
 */
public final class Penetration {

    /** Shapes nearer than this to overlapping count as apart, so a box resting on a face is not pushed. */
    static final double TOUCHING = 1e-7;
    private static final int MAX_GJK_ITERATIONS = 64;
    /** EPA stops once the difference reaches no further than this past its nearest face; it bounds a curved shape's error. */
    private static final double EPA_TOLERANCE = 1e-6;
    private static final int MAX_VERTICES = 128;
    /** A convex polytope has at most 2V - 4 faces. */
    private static final int MAX_FACES = 2 * MAX_VERTICES;
    private static final int MAX_EDGES = 3 * MAX_FACES;
    private static final double TINY = 1e-24;

    /** After a check that found an overlap: the unit direction to move the box out of the shape, and how far. */
    public final double[] normal = new double[3];
    public double depth;

    private double[] centre;
    private double[] half;
    private Shapes.Convex shape;
    /** GJK's simplex, up to 4 points of the difference, the newest last. */
    private final double[] simplex = new double[12];
    private int points;
    private final double[] direction = new double[3];
    private final double[] point = new double[3];
    private final double[] boxPoint = new double[3];
    private final double[] scratch = new double[9];
    private final double[] vertices = new double[MAX_VERTICES * 3];
    private int vertexCount;
    /** Per face its three vertices, wound so that their normal points out of the polytope. */
    private final int[] faces = new int[MAX_FACES * 3];
    /** Per face its unit normal, then its distance from the origin. */
    private final double[] planes = new double[MAX_FACES * 4];
    private int faceCount;
    /** The horizon while EPA adds a vertex: the edges of removed faces that no other removed face shares. */
    private final int[] edges = new int[MAX_EDGES * 2];
    private int edgeCount;

    /**
     * Whether the box at centre {@code c} with half size {@code h} overlaps {@code convex} by more than {@link #TOUCHING}. If it does,
     * moving the box by {@link #normal} times {@link #depth} separates them.
     */
    public boolean boxAgainst(double[] c, double[] h, Shapes.Convex convex) {
        centre = c;
        half = h;
        shape = convex;
        return gjk() && epa();
    }

    /** The difference's point farthest along d. */
    private void support(double dx, double dy, double dz, double[] out) {
        shape.support(dx, dy, dz, out);
        Shapes.boxSupport(centre, half, -dx, -dy, -dz, boxPoint);
        out[0] -= boxPoint[0];
        out[1] -= boxPoint[1];
        out[2] -= boxPoint[2];
    }

    private boolean gjk() {
        double[] d = direction;
        d[0] = shape.place[9] - centre[0];
        d[1] = shape.place[10] - centre[1];
        d[2] = shape.place[11] - centre[2];
        if (dot(d, d) < TINY) {
            d[0] = 1;
        }
        support(d[0], d[1], d[2], point);
        System.arraycopy(point, 0, simplex, 0, 3);
        points = 1;
        d[0] = -point[0];
        d[1] = -point[1];
        d[2] = -point[2];
        for (int i = 0; i < MAX_GJK_ITERATIONS; i++) {
            double length = Math.sqrt(dot(d, d));
            // The origin is a point of the simplex, on the difference's surface.
            if (length < 1e-12) {
                return false;
            }
            support(d[0], d[1], d[2], point);
            // Nothing of the difference lies past the origin along d, so a plane separates the shapes, or they only touch.
            if (dot(point, d) <= TOUCHING * length) {
                return false;
            }
            System.arraycopy(point, 0, simplex, points * 3, 3);
            points++;
            if (points == 2 ? line() : points == 3 ? triangle() : tetrahedron()) {
                return true;
            }
        }
        return false;
    }

    /** Simplex b, a with a the newest. Keeps what is nearest the origin and points d at the origin from it. */
    private boolean line() {
        double ax = simplex[3];
        double ay = simplex[4];
        double az = simplex[5];
        double abx = simplex[0] - ax;
        double aby = simplex[1] - ay;
        double abz = simplex[2] - az;
        if (abx * -ax + aby * -ay + abz * -az > 0) {
            towardTheOrigin(abx, aby, abz, -ax, -ay, -az);
        } else {
            System.arraycopy(simplex, 3, simplex, 0, 3);
            points = 1;
            direction[0] = -ax;
            direction[1] = -ay;
            direction[2] = -az;
        }
        return false;
    }

    /** Simplex c, b, a with a the newest. */
    private boolean triangle() {
        double ax = simplex[6];
        double ay = simplex[7];
        double az = simplex[8];
        double abx = simplex[3] - ax;
        double aby = simplex[4] - ay;
        double abz = simplex[5] - az;
        double acx = simplex[0] - ax;
        double acy = simplex[1] - ay;
        double acz = simplex[2] - az;
        // The triangle's normal.
        double nx = aby * acz - abz * acy;
        double ny = abz * acx - abx * acz;
        double nz = abx * acy - aby * acx;
        // Outside edge ac, in the triangle's plane: (n x ac) . ao.
        if ((ny * acz - nz * acy) * -ax + (nz * acx - nx * acz) * -ay + (nx * acy - ny * acx) * -az > 0) {
            if (acx * -ax + acy * -ay + acz * -az > 0) {
                System.arraycopy(simplex, 6, simplex, 3, 3);
                points = 2;
                towardTheOrigin(acx, acy, acz, -ax, -ay, -az);
                return false;
            }
            return lineAb();
        }
        // Outside edge ab: (ab x n) . ao.
        if ((aby * nz - abz * ny) * -ax + (abz * nx - abx * nz) * -ay + (abx * ny - aby * nx) * -az > 0) {
            return lineAb();
        }
        if (nx * nx + ny * ny + nz * nz < TINY) {
            // The points are in a line.
            return lineAb();
        }
        double side = nx * -ax + ny * -ay + nz * -az >= 0 ? 1 : -1;
        direction[0] = nx * side;
        direction[1] = ny * side;
        direction[2] = nz * side;
        return false;
    }

    private boolean lineAb() {
        System.arraycopy(simplex, 3, simplex, 0, 6);
        points = 2;
        return line();
    }

    /** Simplex d, c, b, a with a the newest: whether it holds the origin, or else the face the origin lies beyond. */
    private boolean tetrahedron() {
        // Each face through a, abc, acd and adb, and the vertex opposite it.
        for (int face = 0; face < 3; face++) {
            int x = face == 0 ? 2 : face == 1 ? 1 : 0;
            int y = face == 0 ? 1 : face == 1 ? 0 : 2;
            int opposite = face == 0 ? 0 : face == 1 ? 2 : 1;
            double ax = simplex[9];
            double ay = simplex[10];
            double az = simplex[11];
            double ux = simplex[x * 3] - ax;
            double uy = simplex[x * 3 + 1] - ay;
            double uz = simplex[x * 3 + 2] - az;
            double vx = simplex[y * 3] - ax;
            double vy = simplex[y * 3 + 1] - ay;
            double vz = simplex[y * 3 + 2] - az;
            double nx = uy * vz - uz * vy;
            double ny = uz * vx - ux * vz;
            double nz = ux * vy - uy * vx;
            if (nx * (simplex[opposite * 3] - ax) + ny * (simplex[opposite * 3 + 1] - ay) + nz * (simplex[opposite * 3 + 2] - az) > 0) {
                nx = -nx;
                ny = -ny;
                nz = -nz;
            }
            if (nx * -ax + ny * -ay + nz * -az > 0) {
                // Keep y, x, a as c, b, a.
                System.arraycopy(simplex, y * 3, scratch, 0, 3);
                System.arraycopy(simplex, x * 3, scratch, 3, 3);
                System.arraycopy(simplex, 9, scratch, 6, 3);
                System.arraycopy(scratch, 0, simplex, 0, 9);
                points = 3;
                return triangle();
            }
        }
        return true;
    }

    /** Points d from the line through a along u at the origin: (u x ao) x u, or any normal of u when the origin is on the line. */
    private void towardTheOrigin(double ux, double uy, double uz, double ox, double oy, double oz) {
        double tx = uy * oz - uz * oy;
        double ty = uz * ox - ux * oz;
        double tz = ux * oy - uy * ox;
        direction[0] = ty * uz - tz * uy;
        direction[1] = tz * ux - tx * uz;
        direction[2] = tx * uy - ty * ux;
        if (dot(direction, direction) < TINY) {
            if (Math.abs(ux) < 0.57) {
                direction[0] = 0;
                direction[1] = uz;
                direction[2] = -uy;
            } else {
                direction[0] = -uz;
                direction[1] = 0;
                direction[2] = ux;
            }
        }
    }

    private boolean epa() {
        vertexCount = 0;
        faceCount = 0;
        System.arraycopy(simplex, 0, vertices, 0, 12);
        vertexCount = 4;
        // Wind the tetrahedron so that face 0, 1, 2 faces away from vertex 3.
        if (orientation(0, 1, 2, 3) > 0) {
            System.arraycopy(vertices, 3, scratch, 0, 3);
            System.arraycopy(vertices, 6, vertices, 3, 3);
            System.arraycopy(scratch, 0, vertices, 6, 3);
        }
        addFace(0, 1, 2);
        addFace(0, 3, 1);
        addFace(0, 2, 3);
        addFace(1, 3, 2);
        while (true) {
            int nearest = -1;
            for (int f = 0; f < faceCount; f++) {
                if (nearest < 0 || planes[f * 4 + 3] < planes[nearest * 4 + 3]) {
                    nearest = f;
                }
            }
            int at = nearest * 4;
            double nx = planes[at];
            double ny = planes[at + 1];
            double nz = planes[at + 2];
            double distance = planes[at + 3];
            support(nx, ny, nz, point);
            boolean done = point[0] * nx + point[1] * ny + point[2] * nz - distance < EPA_TOLERANCE || vertexCount == MAX_VERTICES;
            if (!done && !expand()) {
                done = true;
            }
            if (done) {
                normal[0] = nx;
                normal[1] = ny;
                normal[2] = nz;
                depth = distance;
                return depth > TOUCHING && depth < Double.POSITIVE_INFINITY;
            }
        }
    }

    /** Adds {@link #point} to the polytope, replacing the faces it sees. False, changing nothing, when the arrays would overflow. */
    private boolean expand() {
        edgeCount = 0;
        int seen = 0;
        for (int f = 0; f < faceCount; f++) {
            if (sees(f)) {
                seen++;
            }
        }
        // Each seen face gives at most three horizon edges, each a new face.
        if (faceCount - seen + 3 * seen > MAX_FACES) {
            return false;
        }
        int added = vertexCount++;
        System.arraycopy(point, 0, vertices, added * 3, 3);
        for (int f = faceCount - 1; f >= 0; f--) {
            if (sees(f)) {
                addEdge(faces[f * 3], faces[f * 3 + 1]);
                addEdge(faces[f * 3 + 1], faces[f * 3 + 2]);
                addEdge(faces[f * 3 + 2], faces[f * 3]);
                removeFace(f);
            }
        }
        for (int e = 0; e < edgeCount; e++) {
            addFace(edges[e * 2], edges[e * 2 + 1], added);
        }
        return true;
    }

    private boolean sees(int face) {
        int v = faces[face * 3] * 3;
        int at = face * 4;
        return planes[at] * (point[0] - vertices[v]) + planes[at + 1] * (point[1] - vertices[v + 1])
                + planes[at + 2] * (point[2] - vertices[v + 2]) > 0;
    }

    /** Adds an edge of a removed face, or drops it when the face beside it was removed too, since it then is no horizon. */
    private void addEdge(int a, int b) {
        for (int e = 0; e < edgeCount; e++) {
            if (edges[e * 2] == b && edges[e * 2 + 1] == a) {
                edgeCount--;
                edges[e * 2] = edges[edgeCount * 2];
                edges[e * 2 + 1] = edges[edgeCount * 2 + 1];
                return;
            }
        }
        edges[edgeCount * 2] = a;
        edges[edgeCount * 2 + 1] = b;
        edgeCount++;
    }

    private void addFace(int a, int b, int c) {
        int f = faceCount++;
        faces[f * 3] = a;
        faces[f * 3 + 1] = b;
        faces[f * 3 + 2] = c;
        double ux = vertices[b * 3] - vertices[a * 3];
        double uy = vertices[b * 3 + 1] - vertices[a * 3 + 1];
        double uz = vertices[b * 3 + 2] - vertices[a * 3 + 2];
        double vx = vertices[c * 3] - vertices[a * 3];
        double vy = vertices[c * 3 + 1] - vertices[a * 3 + 1];
        double vz = vertices[c * 3 + 2] - vertices[a * 3 + 2];
        double nx = uy * vz - uz * vy;
        double ny = uz * vx - ux * vz;
        double nz = ux * vy - uy * vx;
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        int at = f * 4;
        if (length < 1e-15) {
            // A sliver face: never nearest, and no point sees it.
            planes[at] = 0;
            planes[at + 1] = 0;
            planes[at + 2] = 0;
            planes[at + 3] = Double.POSITIVE_INFINITY;
            return;
        }
        planes[at] = nx / length;
        planes[at + 1] = ny / length;
        planes[at + 2] = nz / length;
        planes[at + 3] = planes[at] * vertices[a * 3] + planes[at + 1] * vertices[a * 3 + 1] + planes[at + 2] * vertices[a * 3 + 2];
    }

    private void removeFace(int f) {
        faceCount--;
        System.arraycopy(faces, faceCount * 3, faces, f * 3, 3);
        System.arraycopy(planes, faceCount * 4, planes, f * 4, 4);
    }

    /** The sign of (b - a) x (c - a) . (d - a) for vertices a, b, c, d. */
    private double orientation(int a, int b, int c, int d) {
        double ux = vertices[b * 3] - vertices[a * 3];
        double uy = vertices[b * 3 + 1] - vertices[a * 3 + 1];
        double uz = vertices[b * 3 + 2] - vertices[a * 3 + 2];
        double vx = vertices[c * 3] - vertices[a * 3];
        double vy = vertices[c * 3 + 1] - vertices[a * 3 + 1];
        double vz = vertices[c * 3 + 2] - vertices[a * 3 + 2];
        return (uy * vz - uz * vy) * (vertices[d * 3] - vertices[a * 3]) + (uz * vx - ux * vz) * (vertices[d * 3 + 1] - vertices[a * 3 + 1])
                + (ux * vy - uy * vx) * (vertices[d * 3 + 2] - vertices[a * 3 + 2]);
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }
}
