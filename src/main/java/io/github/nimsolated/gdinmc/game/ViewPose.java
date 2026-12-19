package io.github.nimsolated.gdinmc.game;

/**
 * Where the game's world camera stands, and how it sees, for its picture to line up with Minecraft's frame. Minecraft's projection is
 * its perspective times the view bobbing and the hurt tilt, a turn and a shift. A pose folds those into the camera, so the game's
 * camera keeps the plain perspective that Godot's Camera3D takes.
 */
public final class ViewPose {

    /** The camera's place in the game's space. */
    public final float[] origin = new float[3];
    /** The camera's x, y and z axes in the game's space, one after the other, as a Godot Basis's columns. */
    public final float[] basis = new float[9];
    /** The tangents of half the horizontal and the vertical field of view. */
    public float tanHalfFovX;
    public float tanHalfFovY;
    public float near;
    /** Only close: a float projection carries its far plane to about 0.05%. */
    public float far;
    /**
     * Minecraft's depth at a distance d along the view is {@code depthAtInfinity + depthPerInverseDistance / d} in normalized device
     * coordinates, read straight from its projection so a depth written with them matches its own.
     */
    public float depthAtInfinity;
    public float depthPerInverseDistance;
    /** For a pose a VIEW went out with: the tangents at which its picture's left, right, bottom and top edges lie. */
    public float tanLeft;
    public float tanRight;
    public float tanBottom;
    public float tanTop;

    private final double[] rows = new double[9];
    /** A box's corners in this camera's view space, x, y and z for each, the corner's bits picking max x, max y and max z. */
    private final double[] corners = new double[24];
    /** The smallest and largest tangents across and up of what {@link #pixelsShowing} has seen of a box so far. */
    private final double[] tangents = new double[4];
    private final double[] shift = new double[3];
    private final double[] point = new double[3];

    /**
     * Reads Minecraft's frame: {@code projection} and {@code modelView} are column-major, as JOML's {@code get(float[])} writes them, and
     * the camera stands at x, y, z in the world. Nausea's stretch is no turn, so under it the pose is only close.
     */
    public void set(float[] projection, float[] modelView, double cameraX, double cameraY, double cameraZ, Placement placement) {
        // Perspective times bobbing gives rows a*B0, b*B1, e*B2 + f*W and -B2, where B0 to B2 are the bobbing's rows and W picks w.
        double bob2x = -projection[3];
        double bob2y = -projection[7];
        double bob2z = -projection[11];
        double shiftZ = -projection[15];
        double a = Math.sqrt(square(projection[0]) + square(projection[4]) + square(projection[8]));
        double b = Math.sqrt(square(projection[1]) + square(projection[5]) + square(projection[9]));
        double e = projection[2] * bob2x + projection[6] * bob2y + projection[10] * bob2z;
        double f = projection[14] - e * shiftZ;
        depthAtInfinity = (float) -e;
        depthPerInverseDistance = (float) f;
        tanHalfFovX = (float) (1 / a);
        tanHalfFovY = (float) (1 / b);
        near = (float) (f / (e - 1));
        far = (float) (f / (e + 1));
        shift[0] = projection[12] / a;
        shift[1] = projection[13] / b;
        shift[2] = shiftZ;

        // The camera's axes in the world are the rows of the bobbing's turn times the model view's.
        for (int column = 0; column < 3; column++) {
            double view0 = modelView[column * 4];
            double view1 = modelView[column * 4 + 1];
            double view2 = modelView[column * 4 + 2];
            rows[column] = (projection[0] * view0 + projection[4] * view1 + projection[8] * view2) / a;
            rows[3 + column] = (projection[1] * view0 + projection[5] * view1 + projection[9] * view2) / b;
            rows[6 + column] = bob2x * view0 + bob2y * view1 + bob2z * view2;
        }
        point[0] = cameraX;
        point[1] = cameraY;
        point[2] = cameraZ;
        for (int axis = 0; axis < 3; axis++) {
            for (int i = 0; i < 3; i++) {
                point[i] -= shift[axis] * rows[axis * 3 + i];
            }
        }
        placement.toGame(point);
        for (int i = 0; i < 3; i++) {
            origin[i] = (float) point[i];
        }
        for (int axis = 0; axis < 3; axis++) {
            System.arraycopy(rows, axis * 3, point, 0, 3);
            placement.turnToGame(point);
            for (int i = 0; i < 3; i++) {
                basis[axis * 3 + i] = (float) point[i];
            }
        }
    }

    /** Copies {@code other} into this pose. */
    public void copy(ViewPose other) {
        System.arraycopy(other.origin, 0, origin, 0, 3);
        System.arraycopy(other.basis, 0, basis, 0, 9);
        tanHalfFovX = other.tanHalfFovX;
        tanHalfFovY = other.tanHalfFovY;
        near = other.near;
        far = other.far;
        depthAtInfinity = other.depthAtInfinity;
        depthPerInverseDistance = other.depthPerInverseDistance;
        tanLeft = other.tanLeft;
        tanRight = other.tanRight;
        tanBottom = other.tanBottom;
        tanTop = other.tanTop;
    }

    /**
     * Finds the pixels of a picture {@code fullWidth} by {@code fullHeight}, centred on this camera with its edges at the tangents
     * {@code fullTanX} and {@code fullTanY}, that show the box from {@code box[0..2]} to {@code box[3..5]} in the game's space. Only the
     * box's part beyond the near plane counts. The pixels are padded by {@code padding} and widened to whole steps of {@code step} from
     * the picture's bottom left, so a still camera keeps its pixels on the screen's. Puts their left, bottom, right and top edges into
     * {@code rect} and returns whether there are any.
     */
    public boolean pixelsShowing(float[] box, int fullWidth, int fullHeight, float fullTanX, float fullTanY, int padding, int step,
            int[] rect) {
        for (int corner = 0; corner < 8; corner++) {
            double x = box[(corner & 1) == 0 ? 0 : 3] - origin[0];
            double y = box[(corner & 2) == 0 ? 1 : 4] - origin[1];
            double z = box[(corner & 4) == 0 ? 2 : 5] - origin[2];
            for (int axis = 0; axis < 3; axis++) {
                corners[corner * 3 + axis] = basis[axis * 3] * x + basis[axis * 3 + 1] * y + basis[axis * 3 + 2] * z;
            }
        }
        tangents[0] = Double.POSITIVE_INFINITY;
        tangents[1] = Double.NEGATIVE_INFINITY;
        tangents[2] = Double.POSITIVE_INFINITY;
        tangents[3] = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            double depth = -corners[corner * 3 + 2];
            if (depth >= near) {
                see(corners[corner * 3] / depth, corners[corner * 3 + 1] / depth);
            }
            // Where an edge crosses the near plane, the box's cut face has a corner.
            for (int bit = 1; bit < 8; bit <<= 1) {
                int other = corner | bit;
                double otherDepth = -corners[other * 3 + 2];
                if (other != corner && depth >= near != otherDepth >= near) {
                    double t = (near - depth) / (otherDepth - depth);
                    see((corners[corner * 3] + t * (corners[other * 3] - corners[corner * 3])) / near,
                            (corners[corner * 3 + 1] + t * (corners[other * 3 + 1] - corners[corner * 3 + 1])) / near);
                }
            }
        }
        if (tangents[0] > tangents[1]) {
            return false;
        }
        rect[0] = pixelEdge(tangents[0], fullTanX, fullWidth, -padding, step, false);
        rect[1] = pixelEdge(tangents[2], fullTanY, fullHeight, -padding, step, false);
        rect[2] = pixelEdge(tangents[1], fullTanX, fullWidth, padding, step, true);
        rect[3] = pixelEdge(tangents[3], fullTanY, fullHeight, padding, step, true);
        return rect[0] < rect[2] && rect[1] < rect[3];
    }

    private void see(double tanX, double tanY) {
        tangents[0] = Math.min(tangents[0], tanX);
        tangents[1] = Math.max(tangents[1], tanX);
        tangents[2] = Math.min(tangents[2], tanY);
        tangents[3] = Math.max(tangents[3], tanY);
    }

    /** The pixel edge at {@code tan} across a picture {@code pixels} wide whose edges lie at -{@code fullTan} and {@code fullTan}. */
    private static int pixelEdge(double tan, float fullTan, int pixels, int padding, int step, boolean up) {
        double pixel = (tan + fullTan) / (2.0 * fullTan) * pixels + padding;
        double stepped = (up ? Math.ceil(pixel / step) : Math.floor(pixel / step)) * step;
        return (int) Math.max(0, Math.min(pixels, stepped));
    }

    /**
     * Puts into {@code turn} and {@code shift} what takes a point from the view space of {@code picture}'s camera into this camera's:
     * {@code turn * point + shift}, with {@code turn} column-major as a GLSL mat3 takes it.
     */
    public void fromViewOf(ViewPose picture, float[] turn, float[] shift) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                double sum = 0;
                for (int i = 0; i < 3; i++) {
                    sum += (double) basis[row * 3 + i] * picture.basis[column * 3 + i];
                }
                turn[column * 3 + row] = (float) sum;
            }
            double sum = 0;
            for (int i = 0; i < 3; i++) {
                sum += (double) basis[row * 3 + i] * ((double) picture.origin[i] - origin[i]);
            }
            shift[row] = (float) sum;
        }
    }

    private static double square(float value) {
        return (double) value * value;
    }
}
