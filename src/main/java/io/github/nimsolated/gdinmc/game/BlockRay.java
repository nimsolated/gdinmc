package io.github.nimsolated.gdinmc.game;

/**
 * The blocks a straight line passes through, met in order from its start, by Amanatides and Woo's walk: from cell to cell across
 * whichever face the line reaches first. It allocates nothing, so a renderer can walk a line per object each tick.
 */
public final class BlockRay {

    /** Asks about one block, by its whole coordinates. */
    @FunctionalInterface
    public interface CellTest {
        boolean test(int x, int y, int z);
    }

    private BlockRay() {
    }

    /**
     * Whether {@code test} holds for a block the line from one point to the other passes through, the blocks of both ends included.
     * It asks about at most {@code maxCells} blocks, the nearest to the start first, and stops at the first that passes.
     */
    public static boolean any(double fromX, double fromY, double fromZ, double toX, double toY, double toZ, int maxCells,
            CellTest test) {
        int x = (int) Math.floor(fromX);
        int y = (int) Math.floor(fromY);
        int z = (int) Math.floor(fromZ);
        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        // Along the line, as parts of its length: how far one block is on each axis, and where the next face on each axis is.
        double deltaX = stepX == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(dx);
        double deltaY = stepY == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(dy);
        double deltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(dz);
        double nextX = stepX == 0 ? Double.POSITIVE_INFINITY : (stepX > 0 ? x + 1 - fromX : fromX - x) * deltaX;
        double nextY = stepY == 0 ? Double.POSITIVE_INFINITY : (stepY > 0 ? y + 1 - fromY : fromY - y) * deltaY;
        double nextZ = stepZ == 0 ? Double.POSITIVE_INFINITY : (stepZ > 0 ? z + 1 - fromZ : fromZ - z) * deltaZ;
        for (int cells = 0; cells < maxCells; cells++) {
            if (test.test(x, y, z)) {
                return true;
            }
            if (nextX <= nextY && nextX <= nextZ) {
                if (nextX > 1) {
                    return false;
                }
                x += stepX;
                nextX += deltaX;
            } else if (nextY <= nextZ) {
                if (nextY > 1) {
                    return false;
                }
                y += stepY;
                nextY += deltaY;
            } else {
                if (nextZ > 1) {
                    return false;
                }
                z += stepZ;
                nextZ += deltaZ;
            }
        }
        return false;
    }
}
