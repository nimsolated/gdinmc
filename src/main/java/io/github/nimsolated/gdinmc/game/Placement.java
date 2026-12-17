package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.monitor.MonitorPanel;

/**
 * Where the game's space sits in the world, fixed at the game's start, and the maps between the two. The game's origin can be
 * anywhere in a block, its +Y is the world's up, and its forward, -Z, is a facing rounded to a quarter turn. One game unit is one
 * block.
 *
 * <p>Minecraft's blocks reach the game as whole cells, counted on the game's axes from the corner of the block that holds the
 * origin. That corner sits at {@link #cellOrigin} in the game's space, so a cell's corner there is the cell plus that point.
 */
public final class Placement {

    private final double originX;
    private final double originY;
    private final double originZ;
    /** The corner of the block that holds the origin, which the cells count from. */
    private final int cornerX;
    private final int cornerY;
    private final int cornerZ;
    /** That corner in the game's space. */
    private final double cellOriginX;
    private final double cellOriginY;
    private final double cellOriginZ;
    private final int turns;
    private final int cos;
    private final int sin;

    /**
     * The origin at the centre of the Editor Monitor's panel where it floats {@code distance} blocks from the eyes along {@code yaw},
     * as {@link MonitorPanel#floating} puts it, facing {@code yaw}.
     */
    public static Placement ahead(double eyeX, double eyeY, double eyeZ, double yaw, double distance) {
        // A panel's size does not move its centre.
        MonitorPanel panel = MonitorPanel.floating(eyeX, eyeY, eyeZ, yaw, distance, 0, 0);
        return new Placement(panel.centreX(), panel.centreY(), panel.centreZ(), (float) yaw);
    }

    /** The origin at x, y, z. {@code yaw} is Minecraft's: 0 faces south (+Z), 90 west, 180 north, 270 east. */
    public Placement(double x, double y, double z, float yaw) {
        originX = x;
        originY = y;
        originZ = z;
        cornerX = (int) Math.floor(x);
        cornerY = (int) Math.floor(y);
        cornerZ = (int) Math.floor(z);
        turns = (int) Math.floor(yaw / 90f + 0.5f) & 3;
        // Facing north, the game's -Z is already the world's, so the game turns by none; each facing on turns it a quarter more.
        int rotation = (2 - turns) & 3;
        cos = rotation == 0 ? 1 : rotation == 2 ? -1 : 0;
        sin = rotation == 1 ? 1 : rotation == 3 ? -1 : 0;
        double[] corner = {cornerX, cornerY, cornerZ};
        toGame(corner);
        cellOriginX = corner[0];
        cellOriginY = corner[1];
        cellOriginZ = corner[2];
    }

    /**
     * This placement moved {@code blocks} along the game's +X, the Owner's right as they faced at the start, with the same facing. A
     * whole number of blocks keeps the origin where it was in its block, so the cells sit where they did in the game's space.
     */
    public Placement movedRight(int blocks) {
        return new Placement(originX + cos * blocks, originY, originZ - sin * blocks, turns * 90f);
    }

    /** The Owner's facing in quarter turns: 0 south, 1 west, 2 north, 3 east. */
    public int turns() {
        return turns;
    }

    /** The world's block corner x, y, z the cells count from. */
    public int[] corner() {
        return new int[] {cornerX, cornerY, cornerZ};
    }

    /** Where the block corner the cells count from sits in the game's space, x, y, z, each between -1 and 1. */
    public double[] cellOrigin() {
        return new double[] {cellOriginX, cellOriginY, cellOriginZ};
    }

    /** Turns a game point x, y, z into the world's, in place. */
    public void toWorld(double[] point) {
        double x = point[0];
        double z = point[2];
        point[0] = originX + cos * x + sin * z;
        point[1] = originY + point[1];
        point[2] = originZ - sin * x + cos * z;
    }

    /** Turns a world point x, y, z into the game's, in place. */
    public void toGame(double[] point) {
        double x = point[0] - originX;
        double z = point[2] - originZ;
        point[0] = cos * x - sin * z;
        point[1] = point[1] - originY;
        point[2] = sin * x + cos * z;
    }

    /** Turns a world direction x, y, z, such as a movement, into the game's, in place. */
    public void turnToGame(double[] direction) {
        double x = direction[0];
        double z = direction[2];
        direction[0] = cos * x - sin * z;
        direction[2] = sin * x + cos * z;
    }

    /** Turns a game direction x, y, z into the world's, in place. */
    public void turnToWorld(double[] direction) {
        double x = direction[0];
        double z = direction[2];
        direction[0] = cos * x + sin * z;
        direction[2] = -sin * x + cos * z;
    }

    /** Turns a game box min x, y, z then max x, y, z into the world's, in place. A quarter turn keeps a box axis aligned. */
    public void boxToWorld(double[] box) {
        turn(box, 0, 0, 0, -sin, originX, originZ);
        box[1] += originY;
        box[4] += originY;
    }

    /** Turns a world box min x, y, z then max x, y, z into the game's, in place. */
    public void boxToGame(double[] box) {
        turn(box, 0, originX, originZ, sin, 0, 0);
        box[1] -= originY;
        box[4] -= originY;
    }

    /** Turns a box of whole cells, min x, y, z then max x, y, z, into the world's blocks it covers, in place. */
    public void cellsToWorld(double[] box) {
        turn(box, 0, 0, 0, -sin, cornerX, cornerZ);
        box[1] += cornerY;
        box[4] += cornerY;
    }

    /** Turns the world's block x, y, z into the cell that covers the same space, its min corner written to {@code cell} from {@code at}. */
    public void blockToCell(int x, int y, int z, int[] cell, int at) {
        // Block centres, doubled to stay whole, turn onto cell centres.
        int dx = 2 * (x - cornerX) + 1;
        int dz = 2 * (z - cornerZ) + 1;
        cell[at] = Math.floorDiv(cos * dx - sin * dz, 2);
        cell[at + 1] = y - cornerY;
        cell[at + 2] = Math.floorDiv(sin * dx + cos * dz, 2);
    }

    /** Turns boxes inside one block, 6 values each as for a box, from the world's axes to the game's about the block's centre, in place. */
    public void turnInBlock(double[] boxes) {
        for (int at = 0; at < boxes.length; at += 6) {
            turn(boxes, at, 0.5, 0.5, sin, 0.5, 0.5);
        }
    }

    /** Moves the box at {@code at} by minus from, turns it by cos and {@code s} about +Y, then moves it by to, keeping min before max. */
    private void turn(double[] box, int at, double fromX, double fromZ, int s, double toX, double toZ) {
        double minX = box[at] - fromX;
        double minZ = box[at + 2] - fromZ;
        double maxX = box[at + 3] - fromX;
        double maxZ = box[at + 5] - fromZ;
        double x0 = cos * minX - s * minZ;
        double x1 = cos * maxX - s * maxZ;
        double z0 = s * minX + cos * minZ;
        double z1 = s * maxX + cos * maxZ;
        box[at] = Math.min(x0, x1) + toX;
        box[at + 3] = Math.max(x0, x1) + toX;
        box[at + 2] = Math.min(z0, z1) + toZ;
        box[at + 5] = Math.max(z0, z1) + toZ;
    }

    /** Fills {@code matrix} with the game-to-world matrix, columns first, so a renderer can multiply it on the GPU. */
    public void gameToWorld(float[] matrix) {
        matrix[0] = cos;
        matrix[1] = 0;
        matrix[2] = -sin;
        matrix[3] = 0;
        matrix[4] = 0;
        matrix[5] = 1;
        matrix[6] = 0;
        matrix[7] = 0;
        matrix[8] = sin;
        matrix[9] = 0;
        matrix[10] = cos;
        matrix[11] = 0;
        matrix[12] = (float) originX;
        matrix[13] = (float) originY;
        matrix[14] = (float) originZ;
        matrix[15] = 1;
    }
}
