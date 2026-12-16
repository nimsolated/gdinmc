package io.github.nimsolated.gdinmc.game;

/**
 * Where the Owner stood at the game's start, and the map between the game's space and the world's. The game's origin is the
 * block the Owner stood in, its +Y is the world's up, and its forward, -Z, is the Owner's facing rounded to a quarter turn. One
 * game unit is one block.
 */
public final class Placement {

    private final double originX;
    private final double originY;
    private final double originZ;
    private final int turns;
    private final int cos;
    private final int sin;

    /** {@code yaw} is Minecraft's: 0 faces south (+Z), 90 west, 180 north, 270 east. */
    public Placement(double x, double y, double z, float yaw) {
        originX = Math.floor(x);
        originY = Math.floor(y);
        originZ = Math.floor(z);
        turns = (int) Math.floor(yaw / 90f + 0.5f) & 3;
        // Facing north, the game's -Z is already the world's, so the game turns by none; each facing on turns it a quarter more.
        int rotation = (2 - turns) & 3;
        cos = rotation == 0 ? 1 : rotation == 2 ? -1 : 0;
        sin = rotation == 1 ? 1 : rotation == 3 ? -1 : 0;
    }

    /** The Owner's facing in quarter turns: 0 south, 1 west, 2 north, 3 east. */
    public int turns() {
        return turns;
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

    /** Turns a game box min x, y, z then max x, y, z into the world's, in place. A quarter turn keeps a box axis aligned. */
    public void boxToWorld(double[] box) {
        double minX = box[0];
        double minZ = box[2];
        double maxX = box[3];
        double maxZ = box[5];
        double x0 = originX + cos * minX + sin * minZ;
        double x1 = originX + cos * maxX + sin * maxZ;
        double z0 = originZ - sin * minX + cos * minZ;
        double z1 = originZ - sin * maxX + cos * maxZ;
        box[0] = Math.min(x0, x1);
        box[3] = Math.max(x0, x1);
        box[1] += originY;
        box[4] += originY;
        box[2] = Math.min(z0, z1);
        box[5] = Math.max(z0, z1);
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
