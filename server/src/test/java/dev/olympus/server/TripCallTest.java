package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class TripCallTest {
    @Test void whoeverIsFarOutIsNotWaitedFor() {
        assertEquals(TripCall.LEAVE, TripCall.of(true, true, () -> true, CrewStock.YARD + 1));
        assertEquals(TripCall.LEAVE, TripCall.of(true, true, () -> true, Double.POSITIVE_INFINITY));
    }

    @Test void whoeverIsAtTheSiteHelpsToTidyUp() {
        assertEquals(TripCall.HELP, TripCall.of(true, true, () -> true, 3));
    }

    @Test void nobodyIsCalledWhileABlockIsMissing() {
        assertEquals(TripCall.GO_ON, TripCall.of(false, true, () -> true, 100));
    }

    @Test void soilForTheLastClimbIsStillFetched() {
        assertEquals(TripCall.GO_ON, TripCall.of(true, false, () -> true, 100));
    }

    /** The question stops a walk. Asked every tick it would never arrive. */
    @Test void nobodyIsAskedWhoIsNotUnderWayForABlock() {
        BooleanSupplier asked = () -> fail("asked");
        assertEquals(TripCall.GO_ON, TripCall.of(true, false, asked, 3));
        assertEquals(TripCall.GO_ON, TripCall.of(false, true, asked, 3));
    }

    @Test void aFaceForABlockThatStandsIsNotSetAnyMore() {
        assertTrue(TripCall.spent(true, true, true), "still looking for the earth");
        assertTrue(TripCall.spent(true, false, true), "back with it");
        assertTrue(TripCall.spent(true, false, false));
    }

    @Test void aFaceForAnOpenBlockIsSet() {
        assertFalse(TripCall.spent(false, true, true));
        assertFalse(TripCall.spent(false, false, true));
    }

    @Test void whileTheHouseGrowsTheEarthIsBroughtInAnyCase() {
        assertFalse(TripCall.spent(true, true, false), "the next one to climb needs it");
    }

    @Test void nothingIsBrokenOffInTheMiddleOfAStep() {
        assertEquals(TripCall.GO_ON, TripCall.of(true, true, () -> false, 100));
    }
}
