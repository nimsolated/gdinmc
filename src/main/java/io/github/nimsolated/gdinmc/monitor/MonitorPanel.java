package io.github.nimsolated.gdinmc.monitor;

import org.jetbrains.annotations.Nullable;

/**
 * The Editor Monitor's flat panel in space: its centre, its right and up directions (unit length, at right angles) and its size in
 * blocks. A spot on it is (u, v), each from 0 to 1, with (0, 0) at the top left as the viewer in front sees it, as in the editor's
 * picture.
 *
 * <p>Plain numbers only, so the unit tests can check the geometry without Minecraft.
 */
public record MonitorPanel(double centreX, double centreY, double centreZ, double rightX, double rightY, double rightZ, double upX,
        double upY, double upZ, double width, double height) {

    /** Where a ray meets the panel's plane, as a spot that may lie outside the panel. */
    public record Spot(double u, double v) {

        public boolean inside() {
            return u >= 0 && u <= 1 && v >= 0 && v <= 1;
        }
    }

    /** Below this, a ray counts as parallel to the panel. */
    private static final double PARALLEL = 1e-9;

    /**
     * Upright, centred at {@code distance} from the eyes in the direction of {@code yaw} (Minecraft's degrees), and facing the eyes.
     * {@code aspect} is the picture's height over its width.
     */
    public static MonitorPanel floating(double eyeX, double eyeY, double eyeZ, double yaw, double distance, double width, double aspect) {
        double radians = Math.toRadians(yaw);
        double sin = Math.sin(radians);
        double cos = Math.cos(radians);
        // Facing (-sin, 0, cos); the viewer's right is that direction crossed with up.
        return new MonitorPanel(eyeX - sin * distance, eyeY, eyeZ + cos * distance, -cos, 0, -sin, 0, 1, 0, width, width * aspect);
    }

    /** The direction the panel's picture faces, toward its viewer. */
    public double normalX() {
        return rightY * upZ - rightZ * upY;
    }

    public double normalY() {
        return rightZ * upX - rightX * upZ;
    }

    public double normalZ() {
        return rightX * upY - rightY * upX;
    }

    /** The point in space at a spot, which may lie outside the panel. Returns {x, y, z}. */
    public double[] pointAt(double u, double v) {
        double across = (u - 0.5) * width;
        double down = (v - 0.5) * height;
        return new double[] {centreX + rightX * across - upX * down, centreY + rightY * across - upY * down,
                centreZ + rightZ * across - upZ * down};
    }

    /** Where a ray meets the panel's plane, or null when the ray runs parallel to it or points away from it. */
    public @Nullable Spot spotAt(double originX, double originY, double originZ, double directionX, double directionY, double directionZ) {
        double nx = normalX();
        double ny = normalY();
        double nz = normalZ();
        double towards = directionX * nx + directionY * ny + directionZ * nz;
        if (Math.abs(towards) < PARALLEL) {
            return null;
        }
        double along = ((centreX - originX) * nx + (centreY - originY) * ny + (centreZ - originZ) * nz) / towards;
        if (along <= 0) {
            return null;
        }
        double offsetX = originX + directionX * along - centreX;
        double offsetY = originY + directionY * along - centreY;
        double offsetZ = originZ + directionZ * along - centreZ;
        double across = offsetX * rightX + offsetY * rightY + offsetZ * rightZ;
        double up = offsetX * upX + offsetY * upY + offsetZ * upZ;
        return new Spot(across / width + 0.5, 0.5 - up / height);
    }
}
