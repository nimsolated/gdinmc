package io.github.nimsolated.gdinmc.collision;

import io.github.nimsolated.gdinmc.game.GameMessages;

/**
 * The support functions of the convex shapes a game body can have: Godot's box, sphere, capsule, cylinder and convex hull. A
 * support function gives the shape's point farthest along a direction, and that is all {@link Penetration} needs to collide any of
 * them with the Owner's box. Transforms are 12 values, basis.x, basis.y, basis.z then the origin, as the game sends them.
 */
public final class Shapes {

    private Shapes() {
    }

    /** Whether a BODY shape type is convex, so {@link Convex} can hold it. */
    public static boolean convex(int type) {
        return type >= GameMessages.SHAPE_BOX && type <= GameMessages.SHAPE_HULL;
    }

    /** The Owner's box, centre {@code c} and half size {@code h}: its point farthest along d, into {@code out}. */
    static void boxSupport(double[] c, double[] h, double dx, double dy, double dz, double[] out) {
        out[0] = c[0] + (dx >= 0 ? h[0] : -h[0]);
        out[1] = c[1] + (dy >= 0 ? h[1] : -h[1]);
        out[2] = c[2] + (dz >= 0 ? h[2] : -h[2]);
    }

    /** {@code a} after {@code b}, both transforms, into {@code out}, which must be neither. */
    static void compose(double[] a, double[] b, double[] out) {
        for (int column = 0; column < 4; column++) {
            int at = column * 3;
            for (int row = 0; row < 3; row++) {
                double value = a[row] * b[at] + a[3 + row] * b[at + 1] + a[6 + row] * b[at + 2];
                out[at + row] = column == 3 ? value + a[9 + row] : value;
            }
        }
    }

    /** Fills {@code out} with the inverse of the transform {@code t}, and tells whether it has one. */
    static boolean invert(double[] t, double[] out) {
        double a = t[0];
        double b = t[3];
        double c = t[6];
        double d = t[1];
        double e = t[4];
        double f = t[7];
        double g = t[2];
        double h = t[5];
        double i = t[8];
        double ei = e * i - f * h;
        double fg = f * g - d * i;
        double dh = d * h - e * g;
        double determinant = a * ei + b * fg + c * dh;
        if (Math.abs(determinant) < 1e-12) {
            return false;
        }
        double s = 1 / determinant;
        out[0] = ei * s;
        out[1] = fg * s;
        out[2] = dh * s;
        out[3] = (c * h - b * i) * s;
        out[4] = (a * i - c * g) * s;
        out[5] = (b * g - a * h) * s;
        out[6] = (b * f - c * e) * s;
        out[7] = (c * d - a * f) * s;
        out[8] = (a * e - b * d) * s;
        for (int row = 0; row < 3; row++) {
            out[9 + row] = -(out[row] * t[9] + out[3 + row] * t[10] + out[6 + row] * t[11]);
        }
        return true;
    }

    /** Moves the point x, y, z by the transform {@code t}, into {@code out} from {@code at}. */
    static void transform(double[] t, double x, double y, double z, double[] out, int at) {
        out[at] = t[0] * x + t[3] * y + t[6] * z + t[9];
        out[at + 1] = t[1] * x + t[4] * y + t[7] * z + t[10];
        out[at + 2] = t[2] * x + t[5] * y + t[8] * z + t[11];
    }

    /**
     * One convex shape placed in the game's space. The values are Godot's, as BODY carries them. A transform with a scale scales the
     * shape: the support of a linearly moved shape is the moved support along the direction moved back by the transposed basis.
     */
    public static final class Convex {

        private final int type;
        private final float[] values;
        /** From the shape's own space to the game's. */
        final double[] place = new double[12];

        public Convex(int type, float[] values) {
            if (!convex(type)) {
                throw new IllegalArgumentException("Shape type " + type + " is not convex");
            }
            this.type = type;
            this.values = values;
        }

        /** Its point farthest along d in the game's space, into {@code out}. */
        void support(double dx, double dy, double dz, double[] out) {
            double[] t = place;
            // The direction in the shape's own space.
            double x = t[0] * dx + t[1] * dy + t[2] * dz;
            double y = t[3] * dx + t[4] * dy + t[5] * dz;
            double z = t[6] * dx + t[7] * dy + t[8] * dz;
            double sx;
            double sy;
            double sz;
            switch (type) {
                case GameMessages.SHAPE_BOX -> {
                    sx = x >= 0 ? values[0] / 2 : -values[0] / 2;
                    sy = y >= 0 ? values[1] / 2 : -values[1] / 2;
                    sz = z >= 0 ? values[2] / 2 : -values[2] / 2;
                }
                case GameMessages.SHAPE_SPHERE, GameMessages.SHAPE_CAPSULE -> {
                    double length = Math.sqrt(x * x + y * y + z * z);
                    double r = values[0];
                    double scale = length > 0 ? r / length : 0;
                    sx = x * scale;
                    sy = y * scale;
                    sz = z * scale;
                    if (type == GameMessages.SHAPE_CAPSULE) {
                        // Godot's height is the whole capsule's, caps included.
                        double half = Math.max(values[1] / 2 - r, 0);
                        sy += y >= 0 ? half : -half;
                    }
                }
                case GameMessages.SHAPE_CYLINDER -> {
                    double across = Math.sqrt(x * x + z * z);
                    double scale = across > 0 ? values[0] / across : 0;
                    sx = x * scale;
                    sy = y >= 0 ? values[1] / 2 : -values[1] / 2;
                    sz = z * scale;
                }
                default -> {
                    int best = 0;
                    double farthest = Double.NEGATIVE_INFINITY;
                    for (int at = 0; at < values.length; at += 3) {
                        double along = values[at] * x + values[at + 1] * y + values[at + 2] * z;
                        if (along > farthest) {
                            farthest = along;
                            best = at;
                        }
                    }
                    sx = values[best];
                    sy = values[best + 1];
                    sz = values[best + 2];
                }
            }
            transform(t, sx, sy, sz, out, 0);
        }

        /** Its box in the game's space, min x, y, z then max x, y, z, into {@code box}, using {@code point} as scratch. */
        void bounds(double[] box, double[] point) {
            for (int axis = 0; axis < 3; axis++) {
                support(axis == 0 ? -1 : 0, axis == 1 ? -1 : 0, axis == 2 ? -1 : 0, point);
                box[axis] = point[axis];
                support(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0, point);
                box[3 + axis] = point[axis];
            }
        }
    }
}
