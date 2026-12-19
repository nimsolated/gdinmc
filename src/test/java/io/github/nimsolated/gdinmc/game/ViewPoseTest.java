package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The game's camera, set from a pose, sees each world point where Minecraft's frame shows it. */
class ViewPoseTest {

    private static final float FOV_Y = (float) Math.toRadians(70);
    private static final float ASPECT = 16f / 9f;
    private static final float NEAR = 0.05f;
    private static final float FAR = 512;
    private static final double[][] WORLD_POINTS = {{3.5, 64.2, -7.5}, {-20, 70, 40}, {101.25, 58, 99.5}};

    @Test
    void aWorldPointLandsOnTheSameScreenPointWithBobbingAndEveryFacing() {
        float[] bobbing = multiply(translation(0.03f, -0.05f, 0), multiply(rotationZ(0.04f), rotationX(0.06f)));
        float[] projection = multiply(perspective(), bobbing);
        float[] modelView = multiply(rotationX(0.3f), rotationY(2.2f));
        for (float yaw : new float[] {0, 90, 180, 270}) {
            Placement placement = new Placement(10.3, 60.7, -4.2, yaw);
            ViewPose pose = new ViewPose();
            pose.set(projection, modelView, 1.5, 65.62, -2.5, placement);
            for (double[] worldPoint : WORLD_POINTS) {
                assertArrayEquals(minecraftsNdc(projection, modelView, worldPoint, 1.5, 65.62, -2.5), gamesNdc(pose, placement, worldPoint),
                        1e-4f, "facing " + yaw);
            }
        }
    }

    // A 1280x720 picture with the edges of a 70 degree field of view a tenth past the screen's.
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final float TAN_Y = 0.77f;
    private static final float TAN_X = TAN_Y * WIDTH / HEIGHT;

    @Test
    void aSmallFarBoxAsksForWholeStepsRoundItAndPaddingWidensThem() {
        ViewPose pose = poseAt(0, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1});
        int[] rect = new int[4];
        float[] box = {-1, -1, -21, 1, 1, -19};
        assertTrue(pose.pixelsShowing(box, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
        assertArrayEquals(new int[] {576, 320, 704, 448}, rect);
        assertTrue(pose.pixelsShowing(box, WIDTH, HEIGHT, TAN_X, TAN_Y, 64, 64, rect));
        assertArrayEquals(new int[] {512, 256, 768, 512}, rect);
    }

    @Test
    void aBoxBehindTheCameraShowsNothingAndOneRoundItShowsEverything() {
        ViewPose pose = poseAt(0, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1});
        int[] rect = new int[4];
        assertFalse(pose.pixelsShowing(new float[] {-1, -1, 5, 1, 1, 7}, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
        assertTrue(pose.pixelsShowing(new float[] {-5, -5, -5, 5, 5, 5}, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
        assertArrayEquals(new int[] {0, 0, WIDTH, HEIGHT}, rect);
    }

    @Test
    void aBoxTheNearPlaneCutsShowsOnlyItsPartInFront() {
        ViewPose pose = poseAt(0, new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1});
        int[] rect = new int[4];
        // Its nearest left edge in front is x 2 at a distance of 4; its cut face reaches past the right and the top and bottom.
        assertTrue(pose.pixelsShowing(new float[] {2, -1, -4, 4, 1, 4}, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
        assertArrayEquals(new int[] {832, 0, WIDTH, HEIGHT}, rect);
    }

    @Test
    void aTurnedAndMovedCameraSeesTheBoxInItsOwnView() {
        // Facing +z, with its x axis along -x, from x = 10.
        ViewPose pose = poseAt(10, new float[] {-1, 0, 0, 0, 1, 0, 0, 0, -1});
        int[] rect = new int[4];
        assertTrue(pose.pixelsShowing(new float[] {9, -1, 19, 11, 1, 21}, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
        assertArrayEquals(new int[] {576, 320, 704, 448}, rect);
        assertFalse(pose.pixelsShowing(new float[] {9, -1, -21, 11, 1, -19}, WIDTH, HEIGHT, TAN_X, TAN_Y, 0, 64, rect));
    }

    private static ViewPose poseAt(float x, float[] basis) {
        ViewPose pose = new ViewPose();
        pose.origin[0] = x;
        System.arraycopy(basis, 0, pose.basis, 0, 9);
        pose.near = NEAR;
        return pose;
    }

    @Test
    void aFrameWithoutBobbingGivesThePerspectivesOwnValues() {
        ViewPose pose = new ViewPose();
        pose.set(perspective(), rotationY(0.7f), 0, 0, 0, new Placement(0, 0, 0, 180));
        assertEquals(Math.tan(FOV_Y / 2), pose.tanHalfFovY, 1e-6);
        assertEquals(Math.tan(FOV_Y / 2) * ASPECT, pose.tanHalfFovX, 1e-6);
        assertEquals(NEAR, pose.near, 1e-5);
        assertEquals(FAR, pose.far, FAR * 5e-4);
        assertEquals(-(FAR + NEAR) / (NEAR - FAR), pose.depthAtInfinity, 1e-6);
        assertArrayEquals(new float[] {0, 0, 0}, pose.origin, 1e-6f);
    }

    @Test
    void aPointInAnEarlierPicturesViewLandsWhereTheCurrentCameraSeesIt() {
        Placement placement = new Placement(10.3, 60.7, -4.2, 90);
        ViewPose picture = new ViewPose();
        picture.set(perspective(), multiply(rotationX(0.1f), rotationY(2.2f)), 1.5, 65.62, -2.5, placement);
        ViewPose current = new ViewPose();
        current.set(multiply(perspective(), rotationZ(0.04f)), multiply(rotationX(0.3f), rotationY(2.55f)), 2.5, 65.7, -2.1, placement);
        float[] turn = new float[9];
        float[] shift = new float[3];
        current.fromViewOf(picture, turn, shift);
        for (double[] worldPoint : WORLD_POINTS) {
            double[] inPicture = inView(picture, placement, worldPoint);
            float[] moved = new float[3];
            for (int row = 0; row < 3; row++) {
                moved[row] = shift[row];
                for (int column = 0; column < 3; column++) {
                    moved[row] += (float) (turn[column * 3 + row] * inPicture[column]);
                }
            }
            double[] inCurrent = inView(current, placement, worldPoint);
            assertArrayEquals(new float[] {(float) inCurrent[0], (float) inCurrent[1], (float) inCurrent[2]}, moved, 1e-3f);
        }
    }

    private static float[] minecraftsNdc(float[] projection, float[] modelView, double[] worldPoint, double x, double y, double z) {
        float[] relative = {(float) (worldPoint[0] - x), (float) (worldPoint[1] - y), (float) (worldPoint[2] - z), 1};
        float[] clip = transform(multiply(projection, modelView), relative);
        return new float[] {clip[0] / clip[3], clip[1] / clip[3], clip[2] / clip[3]};
    }

    /** What Godot's Camera3D at the pose, its field of view kept on the height, makes of the point. */
    private static float[] gamesNdc(ViewPose pose, Placement placement, double[] worldPoint) {
        double[] view = inView(pose, placement, worldPoint);
        double distance = -view[2];
        double e = (pose.far + pose.near) / (pose.near - pose.far);
        double f = 2.0 * pose.far * pose.near / (pose.near - pose.far);
        return new float[] {(float) (view[0] / (pose.tanHalfFovY * ASPECT) / distance), (float) (view[1] / pose.tanHalfFovY / distance),
                (float) ((e * view[2] + f) / distance)};
    }

    /** Where the pose's camera sees the world point, in its view space. */
    private static double[] inView(ViewPose pose, Placement placement, double[] worldPoint) {
        double[] point = worldPoint.clone();
        placement.toGame(point);
        double[] view = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            for (int i = 0; i < 3; i++) {
                view[axis] += pose.basis[axis * 3 + i] * (point[i] - pose.origin[i]);
            }
        }
        return view;
    }

    /** As JOML's Matrix4f.perspective builds it, column-major. */
    private static float[] perspective() {
        float y = (float) (1 / Math.tan(FOV_Y / 2));
        float[] m = new float[16];
        m[0] = y / ASPECT;
        m[5] = y;
        m[10] = (FAR + NEAR) / (NEAR - FAR);
        m[11] = -1;
        m[14] = 2 * FAR * NEAR / (NEAR - FAR);
        return m;
    }

    private static float[] translation(float x, float y, float z) {
        float[] m = identity();
        m[12] = x;
        m[13] = y;
        m[14] = z;
        return m;
    }

    private static float[] rotationX(float angle) {
        float[] m = identity();
        m[5] = (float) Math.cos(angle);
        m[6] = (float) Math.sin(angle);
        m[9] = (float) -Math.sin(angle);
        m[10] = (float) Math.cos(angle);
        return m;
    }

    private static float[] rotationY(float angle) {
        float[] m = identity();
        m[0] = (float) Math.cos(angle);
        m[2] = (float) -Math.sin(angle);
        m[8] = (float) Math.sin(angle);
        m[10] = (float) Math.cos(angle);
        return m;
    }

    private static float[] rotationZ(float angle) {
        float[] m = identity();
        m[0] = (float) Math.cos(angle);
        m[1] = (float) Math.sin(angle);
        m[4] = (float) -Math.sin(angle);
        m[5] = (float) Math.cos(angle);
        return m;
    }

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = m[5] = m[10] = m[15] = 1;
        return m;
    }

    private static float[] multiply(float[] left, float[] right) {
        float[] m = new float[16];
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += left[k * 4 + row] * right[column * 4 + k];
                }
                m[column * 4 + row] = sum;
            }
        }
        return m;
    }

    private static float[] transform(float[] matrix, float[] vector) {
        float[] result = new float[4];
        for (int row = 0; row < 4; row++) {
            for (int k = 0; k < 4; k++) {
                result[row] += matrix[k * 4 + row] * vector[k];
            }
        }
        return result;
    }
}
