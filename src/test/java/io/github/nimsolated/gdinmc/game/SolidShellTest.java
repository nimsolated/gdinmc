package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SolidShellTest {

    private final SolidShell shell = new SolidShell();

    private boolean holds(int x, int y, int z) {
        for (int at = 0; at < shell.count(); at++) {
            int[] cubes = shell.cubes();
            if (cubes[at * 3] == x && cubes[at * 3 + 1] == y && cubes[at * 3 + 2] == z) {
                return true;
            }
        }
        return false;
    }

    @Test
    void aFlatFloorGivesOnlyItsTopLayer() {
        shell.scan(-16, -16, -16, (x, y, z) -> y < 0);
        assertEquals(SolidShell.WIDTH * SolidShell.WIDTH, shell.count());
        assertEquals(2_304, shell.count());
        assertTrue(holds(0, -1, 0));
        assertFalse(shell.cut());
    }

    @Test
    void aBuriedCubeIsNotSent() {
        shell.scan(-16, -16, -16, (x, y, z) -> y < 0);
        assertFalse(holds(0, -2, 0));
        assertFalse(holds(-16, -16, -16), "The box's own sides open nothing");
    }

    @Test
    void aCubeInTheAirIsSentAlone() {
        shell.scan(-16, -16, -16, (x, y, z) -> x == 3 && y == 4 && z == 5);
        assertEquals(1, shell.count());
        assertTrue(holds(3, 4, 5));
    }

    @Test
    void theCapHolds() {
        // Every solid cell of a checkerboard has open sides, 36,864 of them.
        shell.scan(0, 0, 0, (x, y, z) -> ((x + y + z) & 1) == 0);
        assertEquals(SolidShell.MAX_CUBES, shell.count());
        assertTrue(shell.cut());
        assertTrue(holds(0, SolidShell.HEIGHT - 1, 1), "The top layer comes first");
    }

    @Test
    void theBoxHoldsTheCameraWithin8BlocksOfItsCentre() {
        for (double at = -40; at < 40; at += 0.25) {
            int origin = SolidShell.originOf(at, SolidShell.WIDTH);
            assertEquals(0, Math.floorMod(origin, SolidShell.SNAP));
            double fromCentre = at - (origin + SolidShell.WIDTH / 2.0);
            assertTrue(fromCentre >= -8 && fromCentre < 8, "at " + at + " origin " + origin);
            int originY = SolidShell.originOf(at, SolidShell.HEIGHT);
            double fromMiddle = at - (originY + SolidShell.HEIGHT / 2.0);
            assertTrue(fromMiddle >= -8 && fromMiddle < 8, "at " + at + " origin y " + originY);
        }
    }
}
