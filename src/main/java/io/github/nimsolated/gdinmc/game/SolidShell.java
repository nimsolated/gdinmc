package io.github.nimsolated.gdinmc.game;

/**
 * The full opaque cubes in a box round the camera that have an open side, the only ones a light's shadow can meet. A cube that
 * solid cubes close in on every side casts nothing a nearer cube does not. Plain Java, so the tests run it without Minecraft.
 */
public final class SolidShell {

    /** [P] The box's size along x and z, in blocks. */
    public static final int WIDTH = 48;
    /** [P] The box's size along y, in blocks. */
    public static final int HEIGHT = 32;
    /** The box moves in steps of a chunk section, so a camera that walks about scans again only once it has moved 8 blocks or more. */
    public static final int SNAP = 16;
    /** [P] The most cubes a scan gives. Shadows from 20,000 boxes cost the game's GPU about 0.4 ms a frame. */
    public static final int MAX_CUBES = 20_000;
    public static final int CELLS = WIDTH * HEIGHT * WIDTH;

    /** Whether a cell holds a full opaque cube. */
    @FunctionalInterface
    public interface Cells {
        boolean solid(int x, int y, int z);
    }

    private final boolean[] solid = new boolean[CELLS];
    private final int[] cubes = new int[MAX_CUBES * 3];
    private int count;
    private boolean cut;

    /** The lowest corner, along one axis, of a box of {@code size} blocks that holds {@code at} within 8 blocks of its centre. */
    public static int originOf(double at, int size) {
        return Math.floorDiv((int) Math.floor(at) - size / 2 + SNAP / 2, SNAP) * SNAP;
    }

    /**
     * Reads every cell of the box from {@code (originX, originY, originZ)} and keeps the solid ones with an open side, at most
     * {@link #MAX_CUBES}. A cell outside the box counts as solid, so the box's own sides open nothing.
     */
    public void scan(int originX, int originY, int originZ, Cells cells) {
        for (int y = 0; y < HEIGHT; y++) {
            for (int z = 0; z < WIDTH; z++) {
                for (int x = 0; x < WIDTH; x++) {
                    solid[index(x, y, z)] = cells.solid(originX + x, originY + y, originZ + z);
                }
            }
        }
        count = 0;
        cut = false;
        // From the top down, so past the cap the cubes that go are the deepest, which the sky's light reaches last.
        for (int y = HEIGHT - 1; y >= 0; y--) {
            for (int z = 0; z < WIDTH; z++) {
                for (int x = 0; x < WIDTH; x++) {
                    if (!solid[index(x, y, z)] || !open(x, y, z)) {
                        continue;
                    }
                    if (count == MAX_CUBES) {
                        cut = true;
                        return;
                    }
                    cubes[count * 3] = originX + x;
                    cubes[count * 3 + 1] = originY + y;
                    cubes[count * 3 + 2] = originZ + z;
                    count++;
                }
            }
        }
    }

    /** The last scan's cubes, x, y and z each, in world blocks. Only the first {@link #count} are valid. */
    public int[] cubes() {
        return cubes;
    }

    public int count() {
        return count;
    }

    /** Whether the last scan found more than {@link #MAX_CUBES} cubes and left the rest out. */
    public boolean cut() {
        return cut;
    }

    private boolean open(int x, int y, int z) {
        return x > 0 && !solid[index(x - 1, y, z)]
                || x < WIDTH - 1 && !solid[index(x + 1, y, z)]
                || y > 0 && !solid[index(x, y - 1, z)]
                || y < HEIGHT - 1 && !solid[index(x, y + 1, z)]
                || z > 0 && !solid[index(x, y, z - 1)]
                || z < WIDTH - 1 && !solid[index(x, y, z + 1)];
    }

    private static int index(int x, int y, int z) {
        return (y * WIDTH + z) * WIDTH + x;
    }
}
