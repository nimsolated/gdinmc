package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PictureQualityTest {

    @Test
    void aTooLargePictureStepsDownToTheFloor() {
        assertEquals(60, PictureQuality.lower(75));
        assertEquals(45, PictureQuality.lower(60));
        assertEquals(30, PictureQuality.lower(45));
        assertEquals(-1, PictureQuality.lower(30));
    }

    @Test
    void aQualityBetweenTheStepsStillEndsAtTheFloor() {
        assertEquals(55, PictureQuality.lower(70));
        assertEquals(30, PictureQuality.lower(40));
        assertEquals(-1, PictureQuality.lower(30));
    }

    @Test
    void theQualityCreepsBackUpWhileThereIsRoom() {
        assertEquals(65, PictureQuality.next(60, 20_000, 32 * 1024));
        assertEquals(75, PictureQuality.next(75, 1_000, 32 * 1024));
        assertEquals(60, PictureQuality.next(60, 30_000, 32 * 1024));
    }

    @Test
    void theRoomFollowsTheByteLimit() {
        assertEquals(65, PictureQuality.next(60, 6_000, 8 * 1024));
        assertEquals(60, PictureQuality.next(60, 7_000, 8 * 1024));
    }
}
