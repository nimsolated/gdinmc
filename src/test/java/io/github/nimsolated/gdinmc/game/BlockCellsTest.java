package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The cells the game gets: what changed since the last scan, read from the dirty cells, the newly covered ones and the volatile ones. */
class BlockCellsTest {

    private static final double[] STONE = {0, 0, 0, 1, 1, 1};
    private static final double[] SLAB = {0, 0, 0, 1, 0.5, 1};
    private static final int NO_BLOCK = GameMessages.NO_BLOCK;

    /** Facing north from the world's origin, so the game's cells are the world's blocks and sit on its whole numbers. */
    private final BlockCells cells = new BlockCells(new Placement(0, 0, 0, 180f));
    private final BlockCells.Regions latest = new BlockCells.Regions();
    private final World world = new World();

    @Test
    void aBlockIsAddedChangedAndRemoved() throws ProtocolException {
        regions(-1, -2, -1, 2, 1, 2);
        set(0, -1, 0, STONE);
        assertTrue(cells.scan(world));
        assertArrayEquals(new int[] {0, -1, 0, 0}, changes());
        assertEquals(1, cells.shapes().size());
        assertArrayEquals(STONE, cells.shapes().get(0));
        set(0, -1, 0, SLAB.clone());
        cells.scan(world);
        assertArrayEquals(new int[] {0, -1, 0, 1}, changes());
        set(0, -1, 0, null);
        cells.scan(world);
        assertArrayEquals(new int[] {0, -1, 0, NO_BLOCK}, changes());
        assertEquals(0, cells.size());
    }

    @Test
    void takeSaysWhetherNewRegionsCame() throws ProtocolException {
        latest.add(payload(0, 0, 0, 4, 4, 4));
        assertTrue(latest.fresh());
        assertTrue(cells.take(latest));
        assertFalse(latest.fresh());
        assertFalse(cells.take(latest));
    }

    @Test
    void aSecondScanWithNothingDirtyReadsNothing() throws ProtocolException {
        regions(0, 0, 0, 4, 4, 4);
        world.fill = STONE;
        cells.scan(world);
        assertEquals(64, world.reads);
        world.reads = 0;
        cells.scan(world);
        assertEquals(0, world.reads);
        assertArrayEquals(new int[0], changes());
    }

    @Test
    void aDirtyCellInARegionIsReadOnceAndReported() throws ProtocolException {
        regions(0, 0, 0, 4, 4, 4);
        cells.scan(world);
        world.reads = 0;
        set(1, 2, 3, STONE);
        cells.scan(world);
        assertArrayEquals(new int[] {1, 2, 3, 0}, changes());
        assertEquals(1, world.reads);
        world.reads = 0;
        cells.scan(world);
        assertEquals(0, world.reads);
    }

    @Test
    void aDirtyCellOutsideTheRegionsIsIgnored() throws ProtocolException {
        regions(0, 0, 0, 4, 4, 4);
        cells.scan(world);
        world.reads = 0;
        set(10, 0, 0, STONE);
        cells.scan(world);
        assertEquals(0, world.reads);
        assertArrayEquals(new int[0], changes());
        assertEquals(0, cells.size());
    }

    @Test
    void aRegionMovedByOneCellReadsOneSlab() throws ProtocolException {
        world.fill = STONE;
        regions(0, 0, 0, 3, 3, 3);
        cells.scan(world);
        world.reads = 0;
        regions(1, 0, 0, 4, 3, 3);
        cells.scan(world);
        assertEquals(9, world.reads, "only the x = 3 slab is new");
        // The x = 0 slab left the region, the x = 3 slab came in.
        assertEquals(18, changeCount(), "9 cells left and 9 came");
        assertEquals(27, cells.size());
    }

    @Test
    void aBodyRemovedBeforeRayBoxesCostsNoRead() throws ProtocolException {
        world.fill = STONE;
        int[] body = {0, 0, 0, 3, 3, 3, 1};
        int[] ray = new int[25 * 7];
        for (int piece = 0; piece < 25; piece++) {
            System.arraycopy(new int[] {10 + piece, 0, 0, 11 + piece, 1, 1, 100 + piece}, 0, ray, piece * 7, 7);
        }
        int[] both = Arrays.copyOf(body, body.length + ray.length);
        System.arraycopy(ray, 0, both, body.length, ray.length);
        keyedRegions(both);
        cells.scan(world);
        world.reads = 0;
        // Each ray box now sits one index lower than its old box of the same key.
        keyedRegions(ray);
        cells.scan(world);
        assertEquals(0, world.reads);
        assertEquals(27, changeCount(), "only the body's cells left");
        assertEquals(25, cells.size());
    }

    @Test
    void aBoxWhoseKeyIsNewReadsItsCellsTheOldBoxDidNotHold() throws ProtocolException {
        world.fill = STONE;
        keyedRegions(0, 0, 0, 3, 3, 3, 1);
        cells.scan(world);
        world.reads = 0;
        keyedRegions(1, 0, 0, 4, 3, 3, 2);
        cells.scan(world);
        assertEquals(9, world.reads, "the kept cells are skipped, and the x = 3 slab is read");
    }

    @Test
    void aCellThatLeavesEveryRegionIsReportedAsNoBlock() throws ProtocolException {
        regions(0, 0, 0, 1, 1, 1, 5, 0, 0, 6, 1, 1);
        set(0, 0, 0, STONE);
        set(5, 0, 0, STONE);
        cells.scan(world);
        world.reads = 0;
        regions(5, 0, 0, 6, 1, 1);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, NO_BLOCK}, changes());
        assertEquals(1, cells.size());
        assertEquals(0, world.reads, "the cell left is not read, and the one kept is known");
    }

    @Test
    void aCellAKeptRegionStillCoversStaysAfterTheRegionsMove() throws ProtocolException {
        // Two regions over the same cell; the first moves away, the second keeps it.
        regions(0, 0, 0, 1, 1, 1, 0, 0, 0, 2, 1, 1);
        set(0, 0, 0, STONE);
        cells.scan(world);
        regions(7, 0, 0, 8, 1, 1, 0, 0, 0, 2, 1, 1);
        cells.scan(world);
        assertArrayEquals(new int[0], changes());
        assertEquals(1, cells.size());
    }

    @Test
    void aVolatileCellIsReadEveryScan() throws ProtocolException {
        regions(0, 0, 0, 3, 3, 3);
        double[] piston = STONE.clone();
        set(1, 1, 1, piston);
        world.volatiles.add(List.of(1, 1, 1));
        cells.scan(world);
        world.reads = 0;
        cells.scan(world);
        assertEquals(1, world.reads);
        // Its shape changes with no block change, as a moving piston's does.
        world.put(1, 1, 1, SLAB.clone());
        world.reads = 0;
        cells.scan(world);
        assertEquals(1, world.reads);
        assertArrayEquals(new int[] {1, 1, 1, 1}, changes());
        // Once the block settles, it is read no more.
        world.volatiles.clear();
        cells.scan(world);
        world.reads = 0;
        cells.scan(world);
        assertEquals(0, world.reads);
    }

    @Test
    void anEmptyVolatileCellIsReadEveryScanToo() throws ProtocolException {
        regions(0, 0, 0, 1, 1, 1);
        world.volatiles.add(List.of(0, 0, 0));
        cells.scan(world);
        assertEquals(0, cells.size());
        world.put(0, 0, 0, STONE);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0}, changes());
    }

    @Test
    void theCapCutsAtWholeSlices() throws ProtocolException {
        world.fill = STONE;
        // 10 cubed is 1000 cells and fits; 40 cubed is 64000 and does not; the last is left out with it.
        regions(100, 0, 0, 110, 10, 10, 0, 0, 0, 40, 40, 40, 200, 0, 0, 201, 1, 1);
        assertFalse(cells.scan(world));
        int slices = (BlockCells.MAX_BLOCK_CELLS - 1000) / 1600;
        assertEquals(1000 + slices * 1600, cells.size());
        assertEquals(cells.size(), world.reads);
        world.reads = 0;
        assertFalse(cells.scan(world), "still cut, for the caller's one warning");
        assertEquals(0, world.reads);
        assertEquals(0, changeCount());
        regions(0, 0, 0, 2, 2, 2);
        assertTrue(cells.scan(world));
        assertEquals(8, cells.size());
    }

    @Test
    void aBodyFlungFarAsksForNoMoreThanTheCap() throws ProtocolException {
        world.fill = STONE;
        regions(0, Integer.MIN_VALUE / 2, 0, 1, Integer.MAX_VALUE / 2, 1);
        assertFalse(cells.scan(world));
        assertEquals(0, world.reads);
    }

    @Test
    void aBodyThatFellOutOfTheWorldTakesNoneOfTheCap() throws ProtocolException {
        // The fake world would give stone even there, so a cell read below the world shows up.
        world.fill = STONE;
        world.minY = -64;
        world.maxY = 320;
        // 40 by 1000 by 40 cells, all below the world, then a region across its bottom and one inside it.
        regions(0, -2000, 0, 40, -1000, 40, 50, -70, 0, 51, -62, 1, 60, 0, 0, 62, 2, 2);
        assertTrue(cells.scan(world));
        assertEquals(2 + 8, cells.size());
        assertEquals(cells.size(), world.reads);
    }

    @Test
    void markAllDirtyReadsEverythingOnce() throws ProtocolException {
        regions(0, 0, 0, 4, 4, 4);
        set(1, 1, 1, STONE);
        cells.scan(world);
        // A block that came with no block change of its own.
        world.put(2, 2, 2, STONE);
        cells.markAllDirty();
        world.reads = 0;
        cells.scan(world);
        assertEquals(64, world.reads);
        assertArrayEquals(new int[] {2, 2, 2, 0}, changes());
        world.reads = 0;
        cells.scan(world);
        assertEquals(0, world.reads);
    }

    @Test
    void tooManyDirtyCellsReadEverythingOnce() throws ProtocolException {
        regions(0, 0, 0, 4, 4, 4);
        cells.scan(world);
        for (int i = 0; i <= BlockCells.MAX_BLOCK_CELLS; i++) {
            cells.markDirty(1000 + i, 0, 0);
        }
        world.reads = 0;
        cells.scan(world);
        assertEquals(64, world.reads);
    }

    @Test
    void equalBoxListsShareOneShapeId() throws ProtocolException {
        regions(0, 0, 0, 3, 1, 1);
        set(0, 0, 0, STONE.clone());
        set(2, 0, 0, STONE.clone());
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0, 2, 0, 0, 0}, changes());
        // Another object with the same boxes, as a block whose shape is not cached gives each time.
        set(0, 0, 0, STONE.clone());
        cells.scan(world);
        assertArrayEquals(new int[0], changes());
        assertEquals(1, cells.shapes().size());
    }

    @Test
    void anUnloadedColumnReadsAsAir() throws ProtocolException {
        regions(0, 0, 0, 2, 2, 1);
        world.put(0, 0, 0, STONE);
        world.put(0, 1, 0, STONE);
        world.put(1, 0, 0, STONE);
        world.unloaded.add(List.of(1, 0));
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0, 0, 1, 0, 0}, changes());
        world.unloaded.add(List.of(0, 0));
        cells.markAllDirty();
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, NO_BLOCK, 0, 1, 0, NO_BLOCK}, changes());
    }

    @Test
    void aChunkFarFromEveryRegionReadsNothing() throws ProtocolException {
        world.fill = STONE;
        regions(0, 0, 0, 4, 4, 4);
        cells.scan(world);
        world.reads = 0;
        cells.markChunkDirty(10, -3);
        cells.scan(world);
        assertEquals(0, world.reads);
        assertArrayEquals(new int[0], changes());
    }

    @Test
    void aChunkThatTouchesARegionReadsOnlyItsColumns() throws ProtocolException {
        // The region crosses from chunk 0 into chunk 1 at x 16.
        regions(14, 0, 0, 18, 2, 1);
        cells.scan(world);
        world.put(15, 0, 0, STONE);
        world.put(16, 0, 0, STONE);
        world.reads = 0;
        cells.markChunkDirty(1, 0);
        cells.scan(world);
        assertEquals(4, world.reads, "x 16 and 17, 2 high");
        assertArrayEquals(new int[] {16, 0, 0, 0}, changes());
    }

    @Test
    void anUnloadedChunkReportsItsCellsGone() throws ProtocolException {
        world.fill = STONE;
        regions(-2, 0, 0, 2, 1, 1);
        cells.scan(world);
        world.unloaded.add(List.of(-2, 0));
        world.unloaded.add(List.of(-1, 0));
        cells.markChunkDirty(-1, 0);
        cells.scan(world);
        assertArrayEquals(new int[] {-2, 0, 0, NO_BLOCK, -1, 0, 0, NO_BLOCK}, changes());
        assertEquals(2, cells.size());
    }

    @Test
    void moreChunksThanAScanReadsOneByOneReadEverything() throws ProtocolException {
        world.fill = STONE;
        regions(0, 0, 0, 4, 4, 4);
        cells.scan(world);
        world.reads = 0;
        for (int i = 0; i <= BlockCells.MAX_DIRTY_CHUNKS; i++) {
            cells.markChunkDirty(100 + i, 0);
        }
        cells.scan(world);
        assertEquals(64, world.reads);
    }

    @Test
    void aCellInTwoRegionsChangesOnce() throws ProtocolException {
        regions(0, 0, 0, 1, 1, 1, -1, -1, -1, 2, 2, 2);
        set(0, 0, 0, STONE);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0}, changes());
        set(0, 0, 0, SLAB);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 1}, changes());
    }

    @Test
    void cellsAreTheGamesWhenThePlacementTurns() throws ProtocolException {
        // Facing east, the game's -Z is the world's +X, and the cells count from the origin's block corner, (10, 64, 20).
        BlockCells turned = new BlockCells(new Placement(10.5, 64, 20.5, 270f));
        latest.add(payload(0, -1, -3, 1, 0, -2));
        turned.take(latest);
        world.put(12, 63, 20, SLAB);
        turned.scan(world);
        assertArrayEquals(new int[] {0, -1, -3, 0}, Arrays.copyOf(turned.changes(), turned.changeCount() * 4));
    }

    @Test
    void aBoxTouchesARegionItIsInOrMeetsAndNotOneBesideIt() throws ProtocolException {
        assertFalse(cells.touches(new double[] {0, 0, 0, 1, 1, 1}));
        regions(0, 0, 0, 4, 4, 4, 10, 0, 0, 12, 2, 2);
        assertTrue(cells.touches(new double[] {1.2, 0, 1.2, 2.1, 0.9, 2.1}));
        assertTrue(cells.touches(new double[] {4, 1, 1, 5, 2, 2}));
        assertTrue(cells.touches(new double[] {10.5, 1, 1, 10.7, 3, 1.5}));
        assertFalse(cells.touches(new double[] {4.01, 1, 1, 5, 2, 2}));
        assertFalse(cells.touches(new double[] {1, 4.5, 1, 2, 6, 2}));
        assertFalse(cells.touches(new double[] {6, 0, 0, 9.9, 1, 1}));
    }

    @Test
    void aBoxMeetsTheRegionsWhereTheirCellsSitInTheGame() throws ProtocolException {
        // Facing north, with the origin a quarter, a half and three quarters into its block: cell (0, 0, 0) is the world's block
        // (0, 0, 0) and spans the game's (-0.25, -0.5, -0.75) to (0.75, 0.5, 0.25).
        BlockCells shifted = new BlockCells(new Placement(0.25, 0.5, 0.75, 180f));
        latest.add(payload(0, 0, 0, 1, 1, 1));
        shifted.take(latest);
        assertTrue(shifted.touches(new double[] {0.7, 0.4, 0.2, 1, 1, 1}));
        assertTrue(shifted.touches(new double[] {0.75, -1, -1, 1, 1, 1}));
        assertFalse(shifted.touches(new double[] {0.8, 0, 0, 1, 1, 1}));
        assertFalse(shifted.touches(new double[] {0, 0.55, 0, 0.5, 1, 0.1}));
        assertFalse(shifted.touches(new double[] {0, 0, 0.3, 0.5, 0.4, 0.5}));
        world.put(0, 0, 0, STONE);
        shifted.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0}, Arrays.copyOf(shifted.changes(), shifted.changeCount() * 4));
    }

    /** Takes {@code boxes}, 6 ints each, keyed by their index as a game with the same bodies each time keys them. */
    private void regions(int... boxes) throws ProtocolException {
        latest.add(payload(boxes));
        cells.take(latest);
    }

    /** Takes regions of a box and a key, 7 ints each. */
    private void keyedRegions(int... boxesAndKeys) throws ProtocolException {
        latest.add(keyedPayload(boxesAndKeys));
        cells.take(latest);
    }

    /** Changes a block as a player would: the world changes and the hook marks its cell. */
    private void set(int x, int y, int z, double[] shape) {
        world.put(x, y, z, shape);
        cells.markDirty(x, y, z);
    }

    static ByteBuffer payload(int... boxes) {
        int[] keyed = new int[boxes.length / 6 * GameMessages.REGION_INTS];
        for (int r = 0; r < boxes.length / 6; r++) {
            System.arraycopy(boxes, r * 6, keyed, r * GameMessages.REGION_INTS, 6);
            keyed[r * GameMessages.REGION_INTS + 6] = r;
        }
        return keyedPayload(keyed);
    }

    private static ByteBuffer keyedPayload(int... boxesAndKeys) {
        ByteBuffer payload = ByteBuffer.allocate(4 + boxesAndKeys.length * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt(boxesAndKeys.length / GameMessages.REGION_INTS);
        for (int value : boxesAndKeys) {
            payload.putInt(value);
        }
        return payload.flip();
    }

    private int[] changes() {
        return Arrays.copyOf(cells.changes(), cells.changeCount() * GameMessages.CELL_INTS);
    }

    private int changeCount() {
        return cells.changeCount();
    }

    /** Blocks by position; shapes are box arrays, compared by identity as Minecraft's are. Counts the cells it reads. */
    private static final class World implements BlockCells.Reader {
        private final Map<List<Integer>, double[]> blocks = new HashMap<>();
        private final Set<List<Integer>> unloaded = new HashSet<>();
        private final Set<List<Integer>> volatiles = new HashSet<>();
        private double[] fill;
        private int reads;
        private List<Integer> last;
        /** No height limit, unless a test sets one. */
        private int minY = Integer.MIN_VALUE;
        private int maxY = Integer.MAX_VALUE;

        void put(int x, int y, int z, double[] shape) {
            blocks.put(List.of(x, y, z), shape);
        }

        @Override
        public boolean column(int x, int z) {
            return !unloaded.contains(List.of(x, z));
        }

        @Override
        public Object shape(int x, int y, int z) {
            reads++;
            last = List.of(x, y, z);
            return blocks.getOrDefault(last, fill);
        }

        @Override
        public boolean volatileShape() {
            return volatiles.contains(last);
        }

        @Override
        public double[] boxes(Object shape) {
            return ((double[]) shape).clone();
        }

        @Override
        public int minBuildHeight() {
            return minY;
        }

        @Override
        public int maxBuildHeight() {
            return maxY;
        }
    }
}
