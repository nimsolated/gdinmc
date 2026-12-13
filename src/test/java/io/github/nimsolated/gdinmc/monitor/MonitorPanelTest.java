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

    /** A 90 degree view across and about 59 up, as at a 16:9 window: tangents 1 and 9/16. */
    private static MonitorPanel focusedSouth(double pitch) {
        return MonitorPanel.focused(0, 0, 0, 0, pitch, 2, 9.0 / 16, 1, 9.0 / 16, 0.9);
    }

    @Test
    void inFocusThePanelFillsTheShareOfTheViewItIsGiven() {
        MonitorPanel panel = focusedSouth(0);
        double[] centre = panel.pointAt(0.5, 0.5);
        double[] rightEdge = panel.pointAt(1, 0.5);
        double[] topEdge = panel.pointAt(0.5, 0);
        // Seen from the eyes, the edges sit at 0.9 of the view's half angles.
        assertEquals(0.9, -rightEdge[0] / rightEdge[2], CLOSE);
        assertEquals(0.9 * 9.0 / 16, topEdge[1] / topEdge[2], CLOSE);
        assertEquals(0, centre[0], CLOSE);
        assertEquals(0, centre[1], CLOSE);
    }

    @Test
    void inFocusThePanelFollowsThePitchAndFacesTheEyes() {
        MonitorPanel panel = focusedSouth(30);
        double[] centre = panel.pointAt(0.5, 0.5);
        double distance = Math.sqrt(centre[0] * centre[0] + centre[1] * centre[1] + centre[2] * centre[2]);
        // Looking 30 degrees down and south.
        assertArrayEquals(new double[] {0, -0.5, Math.sqrt(3) / 2}, new double[] {centre[0] / distance, centre[1] / distance,
                centre[2] / distance}, CLOSE);
        assertArrayEquals(new double[] {0, 0.5, -Math.sqrt(3) / 2}, new double[] {panel.normalX(), panel.normalY(), panel.normalZ()},
                CLOSE);
        Spot spot = panel.spotAt(0, 0, 0, centre[0], centre[1], centre[2]);
        assertNotNull(spot);
        assertEquals(0.5, spot.u(), CLOSE);
        assertEquals(0.5, spot.v(), CLOSE);
    }

    @Test
    void theBlendRunsFromOnePanelToTheOther() {
        MonitorPanel from = southOfOrigin();
        MonitorPanel to = focusedSouth(30);
        MonitorPanel start = MonitorPanel.blend(from, to, 0);
        assertArrayEquals(from.pointAt(0, 0), start.pointAt(0, 0), CLOSE);
        assertArrayEquals(from.pointAt(1, 1), start.pointAt(1, 1), CLOSE);
        MonitorPanel end = MonitorPanel.blend(from, to, 1);
        assertArrayEquals(to.pointAt(0, 0), end.pointAt(0, 0), CLOSE);
        assertArrayEquals(to.pointAt(1, 1), end.pointAt(1, 1), CLOSE);
    }

    @Test
    void halfWayTheBlendKeepsRightAndUpSquare() {
        MonitorPanel half = MonitorPanel.blend(MonitorPanel.floating(0, 0, 0, 0, 2, 2, 0.5), focusedSouth(60), 0.5);
        assertEquals(1, half.rightX() * half.rightX() + half.rightY() * half.rightY() + half.rightZ() * half.rightZ(), CLOSE);
        assertEquals(1, half.upX() * half.upX() + half.upY() * half.upY() + half.upZ() * half.upZ(), CLOSE);
        assertEquals(0, half.rightX() * half.upX() + half.rightY() * half.upY() + half.rightZ() * half.upZ(), CLOSE);
    }

    @Test
    void panelsFacingOppositeWaysTurnAroundHalfWay() {
        MonitorPanel south = southOfOrigin();
        MonitorPanel north = MonitorPanel.floating(0, 0, 0, 180, 2, 2, 0.5);
        assertEquals(-1, MonitorPanel.blend(south, north, 0.4).normalZ(), CLOSE);
        assertEquals(1, MonitorPanel.blend(south, north, 0.6).normalZ(), CLOSE);
        assertEquals(north, MonitorPanel.blend(south, north, 0.5));
    }
}
