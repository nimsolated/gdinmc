package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The blocks a line passes through, in the order it meets them. */
class BlockRayTest {

    private final List<Integer> asked = new ArrayList<>();

    @Test
    void aLineAlongAnAxisMeetsEachBlockOnIt() {
        assertFalse(walk(0.5, 0.5, 0.5, 3.5, 0.5, 0.5, 64));
        assertAsked(0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0);
        asked.clear();
        assertFalse(walk(0.5, 2.5, 0.5, 0.5, -0.5, 0.5, 64));
        assertAsked(0, 2, 0, 0, 1, 0, 0, 0, 0, 0, -1, 0);
    }

    @Test
    void aDiagonalLineCrossesTheFaceItReachesFirst() {
        // x crosses a face at 0.4 and 0.9 of the way, y at 0.5.
        assertFalse(walk(0.2, 0.5, 0.5, 2.2, 1.5, 0.5, 64));
        assertAsked(0, 0, 0, 1, 0, 0, 1, 1, 0, 2, 1, 0);
        asked.clear();
        // Toward the negative corner: x at 0.29, z at 0.36, y at 0.42, then x again at 0.88.
        assertFalse(walk(0.5, 0.5, 0.5, -1.2, -0.7, -0.9, 64));
        assertAsked(0, 0, 0, -1, 0, 0, -1, 0, -1, -1, -1, -1, -2, -1, -1);
    }

    @Test
    void theWalkStopsAtTheCellCap() {
        assertFalse(walk(0.5, 0.5, 0.5, 10.5, 0.5, 0.5, 3, 5), "the block that passes lies past the cap");
        assertAsked(0, 0, 0, 1, 0, 0, 2, 0, 0);
    }

    @Test
    void theWalkStopsAtTheFirstBlockThatPasses() {
        assertTrue(walk(0.5, 0.5, 0.5, 10.5, 0.5, 0.5, 64, 2));
        assertAsked(0, 0, 0, 1, 0, 0, 2, 0, 0);
    }

    @Test
    void aLineInsideOneBlockMeetsOnlyThatBlock() {
        assertFalse(walk(0.25, 0.75, 0.5, 0.75, 0.25, 0.5, 64));
        assertAsked(0, 0, 0);
    }

    @Test
    void aLineOfNoLengthMeetsTheBlockItIsIn() {
        assertFalse(walk(1.5, -2.5, 3.5, 1.5, -2.5, 3.5, 64));
        assertAsked(1, -3, 3);
    }

    /** Walks the line, keeping each block asked about; no block passes. */
    private boolean walk(double fromX, double fromY, double fromZ, double toX, double toY, double toZ, int maxCells) {
        return walk(fromX, fromY, fromZ, toX, toY, toZ, maxCells, Integer.MIN_VALUE);
    }

    /** Walks the line, keeping each block asked about; the block at {@code passingX} on the x axis passes. */
    private boolean walk(double fromX, double fromY, double fromZ, double toX, double toY, double toZ, int maxCells, int passingX) {
        return BlockRay.any(fromX, fromY, fromZ, toX, toY, toZ, maxCells, (x, y, z) -> {
            asked.addAll(List.of(x, y, z));
            return x == passingX && y == 0 && z == 0;
        });
    }

    private void assertAsked(int... cells) {
        assertArrayEquals(cells, asked.stream().mapToInt(Integer::intValue).toArray());
    }
}
