package io.github.nimsolated.gdinmc.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MonitorPlacementTest {

    /** The tangent of half the view's width at Minecraft's default field of view, 70 degrees high, in a 16:9 window. */
    private static final double DEFAULT_TAN_HALF_VIEW_WIDTH = Math.tan(Math.toRadians(35)) * 16 / 9;

    @Test
    void theDefaultPanelAtRestGetsHalfSizePictures() {
        assertEquals(2, MonitorPlacement.pictureDivisor(MonitorPlacement.DEFAULT_WIDTH, MonitorPlacement.DEFAULT_DISTANCE,
                DEFAULT_TAN_HALF_VIEW_WIDTH));
    }

    @Test
    void aPanelThatFillsMostOfTheViewGetsFullSizePictures() {
        assertEquals(1, MonitorPlacement.pictureDivisor(MonitorPlacement.MAX_WIDTH, MonitorPlacement.MIN_DISTANCE,
                DEFAULT_TAN_HALF_VIEW_WIDTH));
    }

    @Test
    void theAnchorStaysWhileThePlayerLooksAroundIt() {
        MonitorPlacement placement = new MonitorPlacement();
        placement.reset(10);
        for (int tick = 0; tick < 40; tick++) {
            placement.tick(10 + 59);
        }
        assertEquals(10, placement.anchorYaw());
        assertFalse(placement.swinging());
    }

    @Test
    void theAnchorSwingsToThePlayerOnceTheyTurnPastTheFollowAngle() {
        MonitorPlacement placement = new MonitorPlacement();
        placement.reset(10);
        placement.tick(10 + 61);
        assertTrue(placement.swinging());
        int ticks = 1;
        while (placement.swinging()) {
            placement.tick(10 + 61);
            ticks++;
        }
        assertEquals(71, placement.anchorYaw());
        // About a third of a second.
        assertTrue(ticks <= 8, "The swing took " + ticks + " ticks");
    }

    @Test
    void theSwingTakesTheShortWayAcrossTheWrap() {
        MonitorPlacement placement = new MonitorPlacement();
        placement.reset(170);
        // -170 is 20 degrees past 180 from 170, so only 20 away: no swing.
        placement.tick(-170);
        assertFalse(placement.swinging());
        // -100 is 90 degrees away the short way round.
        placement.tick(-100);
        assertTrue(placement.anchorYaw() > 170, "Swung the long way to " + placement.anchorYaw());
        while (placement.swinging()) {
            placement.tick(-100);
        }
        assertEquals(-100, placement.anchorYaw());
    }

    @Test
    void theSwingFollowsAPlayerWhoSpunAround() {
        MonitorPlacement placement = new MonitorPlacement();
        placement.reset(0);
        placement.tick(720 + 90);
        while (placement.swinging()) {
            placement.tick(720 + 90);
        }
        assertEquals(810, placement.anchorYaw());
    }

    @Test
    void theYawBetweenTicksLiesBetweenThem() {
        MonitorPlacement placement = new MonitorPlacement();
        placement.reset(0);
        placement.tick(100);
        double after = placement.anchorYaw();
        assertEquals(0, placement.anchorYaw(0f));
        assertEquals(after, placement.anchorYaw(1f));
        assertEquals(after / 2, placement.anchorYaw(0.5f), 1e-9);
    }

    @Test
    void anglesWrapIntoOneTurn() {
        assertEquals(-180, MonitorPlacement.wrapDegrees(180));
        assertEquals(170, MonitorPlacement.wrapDegrees(-190));
        assertEquals(90, MonitorPlacement.wrapDegrees(810));
        assertEquals(30, MonitorPlacement.wrapDegrees(-690));
    }
}
