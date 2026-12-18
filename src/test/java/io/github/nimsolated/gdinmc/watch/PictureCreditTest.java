package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PictureCreditTest {

    private static final PictureSize SIZE = WatchLimits.DEFAULT.maxSize();
    private static final int BYTES = WatchLimits.DEFAULT.maxBytes();

    private final PictureCredit credit = new PictureCredit();

    @Test
    void onePictureAnswersTheCreditItWasEncodedFor() {
        assertFalse(credit.take(SIZE, BYTES), "no credit held");
        credit.give(SIZE, BYTES);
        assertTrue(credit.take(SIZE, BYTES));
        assertFalse(credit.held());
        assertFalse(credit.take(SIZE, BYTES), "one picture a credit");
    }

    @Test
    void aPictureForTheOldLimitsLeavesTheNewCreditToTheNextEncode() {
        credit.give(SIZE, BYTES);
        // The server's limits change while the encode for the first credit runs.
        PictureSize smaller = new PictureSize(320, 180);
        credit.give(smaller, BYTES);
        assertFalse(credit.take(SIZE, BYTES), "a picture larger than the new credit allows");
        credit.give(SIZE, BYTES / 2);
        assertFalse(credit.take(SIZE, BYTES), "a picture whose tiles may be over the new byte limit's share");
        assertTrue(credit.held());
        assertEquals(SIZE, credit.maxSize());
        assertEquals(BYTES / 2, credit.maxBytes());
        assertTrue(credit.take(SIZE, BYTES / 2), "the next encode, for the new limits");
    }
}
