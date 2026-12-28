package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class FaceWorkTest {
    private static boolean fits(boolean own, int left, int atHand, int coming, boolean part) {
        return FaceWork.fits(own, left, () -> new CrewStock.Cover(atHand, coming), () -> part);
    }

    @Test void whoHasTheLogDoesItWhateverTheOthersHave() {
        assertTrue(FaceWork.fits(true, 20, () -> fail("asked the crew"), () -> fail("asked for a part")));
    }

    @Test void whoHasNoneLeavesItToTheOthersWhenTheyHaveEnough() {
        assertFalse(fits(false, 20, 20, 0, false));
        assertFalse(fits(false, 20, 8, 12, false));
    }

    @Test void whoHasNoneGoesForOneWhenTheCrewIsShort() { assertTrue(fits(false, 20, 8, 11, false)); }

    @Test void aPartOfTheOnlyPackIsAWayToo() { assertTrue(fits(false, 20, 20, 0, true)); }
}
