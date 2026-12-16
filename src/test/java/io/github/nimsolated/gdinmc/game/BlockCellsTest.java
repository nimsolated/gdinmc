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

/** The cells the game gets: what changed since the last scan, by one rescan of the regions. */
class BlockCellsTest {

    private static final double[] STONE = {0, 0, 0, 1, 1, 1};
    private static final double[] SLAB = {0, 0, 0, 1, 0.5, 1};
    private static final int NO_BLOCK = GameMessages.NO_BLOCK;

    /** Facing north from a block corner at the world's origin, so the game's cells are the world's blocks. */
    private final BlockCells cells = new BlockCells(new Placement(0.5, 0, 0.5, 180f));
    private final BlockCells.Regions latest = new BlockCells.Regions();
    private final World world = new World();

    @Test
    void aBlockIsAddedChangedAndRemoved() throws ProtocolException {
        regions(-1, -2, -1, 2, 1, 2);
        world.put(0, -1, 0, STONE);
        assertTrue(cells.scan(world));
        assertArrayEquals(new int[] {0, -1, 0, 0}, changes());
        assertEquals(1, cells.shapes().size());
        assertArrayEquals(STONE, cells.shapes().get(0));
        cells.scan(world);
        assertArrayEquals(new int[0], changes(), "an unchanged block sends nothing");
        world.put(0, -1, 0, SLAB.clone());
        cells.scan(world);
        assertArrayEquals(new int[] {0, -1, 0, 1}, changes());
        world.put(0, -1, 0, null);
        cells.scan(world);
        assertArrayEquals(new int[] {0, -1, 0, NO_BLOCK}, changes());
        assertEquals(0, cells.size());
    }

    @Test
    void equalBoxListsShareOneShapeId() throws ProtocolException {
        regions(0, 0, 0, 3, 1, 1);
        world.put(0, 0, 0, STONE.clone());
        world.put(2, 0, 0, STONE.clone());
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0, 2, 0, 0, 0}, changes());
        // Another object with the same boxes, as a block whose shape is not cached gives each time.
        world.put(0, 0, 0, STONE.clone());
        cells.scan(world);
        assertArrayEquals(new int[0], changes());
        assertEquals(1, cells.shapes().size());
    }

    @Test
    void aCellThatLeavesEveryRegionIsRemoved() throws ProtocolException {
        regions(0, 0, 0, 1, 1, 1, 5, 0, 0, 6, 1, 1);
        world.put(0, 0, 0, STONE);
        world.put(5, 0, 0, STONE);
        cells.scan(world);
        regions(5, 0, 0, 6, 1, 1);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, NO_BLOCK}, changes());
        assertEquals(1, cells.size());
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
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, NO_BLOCK, 0, 1, 0, NO_BLOCK}, changes());
    }

    @Test
    void aCellInTwoRegionsChangesOnce() throws ProtocolException {
        regions(0, 0, 0, 1, 1, 1, -1, -1, -1, 2, 2, 2);
        world.put(0, 0, 0, STONE);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 0}, changes());
        world.put(0, 0, 0, SLAB);
        cells.scan(world);
        assertArrayEquals(new int[] {0, 0, 0, 1}, changes());
    }

    @Test
    void theScanStopsAtTheCap() throws ProtocolException {
        world.fill = STONE;
        // 40 cubed is 64000 cells, past the cap.
        regions(0, 0, 0, 40, 40, 40);
        assertFalse(cells.scan(world));
        assertEquals(BlockCells.MAX_BLOCK_CELLS, cells.size());
        assertEquals(BlockCells.MAX_BLOCK_CELLS, cells.changeCount());
        regions(0, 0, 0, 2, 2, 2);
        assertTrue(cells.scan(world));
        assertEquals(8, cells.size());
    }

    @Test
    void cellsAreTheGamesWhenThePlacementTurns() throws ProtocolException {
        // Facing east, the game's -Z is the world's +X, and the origin is the block at (10, 64, 20).
        BlockCells turned = new BlockCells(new Placement(10.5, 64, 20.5, 270f));
        latest.add(payload(0, -1, -3, 1, 0, -2));
        turned.take(latest);
        world.put(12, 63, 20, SLAB);
        turned.scan(world);
        assertArrayEquals(new int[] {0, -1, -3, 0}, Arrays.copyOf(turned.changes(), turned.changeCount() * 4));
    }

    private void regions(int... boxes) throws ProtocolException {
        latest.add(payload(boxes));
        cells.take(latest);
    }

    private static ByteBuffer payload(int... boxes) {
        ByteBuffer payload = ByteBuffer.allocate(4 + boxes.length * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt(boxes.length / GameMessages.REGION_INTS);
        for (int value : boxes) {
            payload.putInt(value);
        }
        return payload.flip();
    }

    private int[] changes() {
        return Arrays.copyOf(cells.changes(), cells.changeCount() * GameMessages.CELL_INTS);
    }

    /** Blocks by position; shapes are box arrays, compared by identity as Minecraft's are. */
    private static final class World implements BlockCells.Reader {
        private final Map<List<Integer>, double[]> blocks = new HashMap<>();
        private final Set<List<Integer>> unloaded = new HashSet<>();
        private double[] fill;

        void put(int x, int y, int z, double[] shape) {
            blocks.put(List.of(x, y, z), shape);
        }

        @Override
        public boolean column(int x, int z) {
            return !unloaded.contains(List.of(x, z));
        }

        @Override
        public Object shape(int x, int y, int z) {
            return blocks.getOrDefault(List.of(x, y, z), fill);
        }

        @Override
        public double[] boxes(Object shape) {
            return ((double[]) shape).clone();
        }
    }
}
