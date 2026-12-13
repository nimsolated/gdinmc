package io.github.nimsolated.gdinmc.monitor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.monitor.MonitorPanel.Spot;
import org.junit.jupiter.api.Test;

class MonitorPanelTest {

    private static final double CLOSE = 1e-9;

    /** A player at the origin looking south (+Z), with a 2-wide, 1-high panel 2 blocks ahead. */
    private static MonitorPanel southOfOrigin() {
        return MonitorPanel.floating(0, 0, 0, 0, 2, 2, 0.5);
    }

    @Test
    void theFloatingPanelSitsAheadAtEyeHeightAndFacesTheEyes() {
        MonitorPanel panel = southOfOrigin();
        assertArrayEquals(new double[] {0, 0, 2}, panel.pointAt(0.5, 0.5), CLOSE);
        assertEquals(1, panel.height(), CLOSE);
        // Facing south, the viewer's right is west (-X), so the top left corner is east (+X) and up.
        assertArrayEquals(new double[] {1, 0.5, 2}, panel.pointAt(0, 0), CLOSE);
        assertArrayEquals(new double[] {-1, -0.5, 2}, panel.pointAt(1, 1), CLOSE);
        assertArrayEquals(new double[] {0, 0, -1}, new double[] {panel.normalX(), panel.normalY(), panel.normalZ()}, CLOSE);
    }

    @Test
    void aYawOf90PutsThePanelWest() {
        MonitorPanel panel = MonitorPanel.floating(5, 64, 5, 90, 2, 2, 0.5);
        assertArrayEquals(new double[] {3, 64, 5}, panel.pointAt(0.5, 0.5), CLOSE);
    }

    @Test
    void aRayThroughTheCentreMeetsTheMiddleSpot() {
        Spot spot = southOfOrigin().spotAt(0, 0, 0, 0, 0, 1);
        assertNotNull(spot);
        assertEquals(0.5, spot.u(), CLOSE);
        assertEquals(0.5, spot.v(), CLOSE);
        assertTrue(spot.inside());
    }

    @Test
    void spotsAndPointsAgree() {
        MonitorPanel panel = MonitorPanel.floating(1, 2, 3, 37, 2.5, 2.5, 0.56);
        for (double[] uv : new double[][] {{0.1, 0.2}, {0.9, 0.7}, {0.5, 0.0}, {1.0, 1.0}}) {
            double[] point = panel.pointAt(uv[0], uv[1]);
            Spot spot = panel.spotAt(1, 2, 3, point[0] - 1, point[1] - 2, point[2] - 3);
            assertNotNull(spot);
            assertEquals(uv[0], spot.u(), 1e-9);
            assertEquals(uv[1], spot.v(), 1e-9);
        }
    }

    @Test
    void aRayPastTheEdgeLandsOutside() {
        Spot spot = southOfOrigin().spotAt(0, 0, 0, 1, 0, 1);
        assertNotNull(spot);
        assertFalse(spot.inside());
        assertTrue(spot.u() < 0, "Past the left edge, which is east: " + spot.u());
    }

    @Test
    void aRayParallelToThePanelOrAwayFromItMisses() {
        assertNull(southOfOrigin().spotAt(0, 0, 0, 1, 0, 0));
        assertNull(southOfOrigin().spotAt(0, 0, 0, 0, 0, -1));
    }
}
