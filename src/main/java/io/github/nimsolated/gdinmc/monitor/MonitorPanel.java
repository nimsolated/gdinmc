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
        return ahead(eyeX, eyeY, eyeZ, yaw, 0, distance, width, width * aspect);
    }

    /**
     * Straight ahead along the look direction ({@code yaw} and {@code pitch} in Minecraft's degrees), facing the eyes, as near as it
     * can be while it fills no more than {@code fill} of the view either way. {@code tanHalfWidth} and {@code tanHalfHeight} are the
     * tangents of half the view's angle across and up.
     */
    public static MonitorPanel focused(double eyeX, double eyeY, double eyeZ, double yaw, double pitch, double width, double aspect,
            double tanHalfWidth, double tanHalfHeight, double fill) {
        double height = width * aspect;
        double distance = Math.max(width / tanHalfWidth, height / tanHalfHeight) / 2 / fill;
        return ahead(eyeX, eyeY, eyeZ, yaw, pitch, distance, width, height);
    }

    /**
     * Part way from {@code from} ({@code t} 0) to {@code to} ({@code t} 1). Right and up stay unit length and at right angles. Between
     * two panels that face opposite ways it turns around half way.
     */
    public static MonitorPanel blend(MonitorPanel from, MonitorPanel to, double t) {
        double rightX = lerp(from.rightX, to.rightX, t);
        double rightY = lerp(from.rightY, to.rightY, t);
        double rightZ = lerp(from.rightZ, to.rightZ, t);
        double rightLength = Math.sqrt(rightX * rightX + rightY * rightY + rightZ * rightZ);
        double upX = lerp(from.upX, to.upX, t);
        double upY = lerp(from.upY, to.upY, t);
        double upZ = lerp(from.upZ, to.upZ, t);
        if (rightLength < PARALLEL) {
            return t < 0.5 ? from : to;
        }
        rightX /= rightLength;
        rightY /= rightLength;
        rightZ /= rightLength;
        double alongRight = upX * rightX + upY * rightY + upZ * rightZ;
        upX -= alongRight * rightX;
        upY -= alongRight * rightY;
        upZ -= alongRight * rightZ;
        double upLength = Math.sqrt(upX * upX + upY * upY + upZ * upZ);
        if (upLength < PARALLEL) {
            return t < 0.5 ? from : to;
        }
        return new MonitorPanel(lerp(from.centreX, to.centreX, t), lerp(from.centreY, to.centreY, t), lerp(from.centreZ, to.centreZ, t),
                rightX, rightY, rightZ, upX / upLength, upY / upLength, upZ / upLength, lerp(from.width, to.width, t),
                lerp(from.height, to.height, t));
    }

    private static MonitorPanel ahead(double eyeX, double eyeY, double eyeZ, double yaw, double pitch, double distance, double width,
            double height) {
        double sinYaw = Math.sin(Math.toRadians(yaw));
        double cosYaw = Math.cos(Math.toRadians(yaw));
        double sinPitch = Math.sin(Math.toRadians(pitch));
        double cosPitch = Math.cos(Math.toRadians(pitch));
        // Looking along (-sin yaw cos pitch, -sin pitch, cos yaw cos pitch). The viewer's right stays level, and up is right crossed
        // with the look.
        return new MonitorPanel(eyeX - sinYaw * cosPitch * distance, eyeY - sinPitch * distance, eyeZ + cosYaw * cosPitch * distance,
                -cosYaw, 0, -sinYaw, -sinYaw * sinPitch, cosPitch, cosYaw * sinPitch, width, height);
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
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
