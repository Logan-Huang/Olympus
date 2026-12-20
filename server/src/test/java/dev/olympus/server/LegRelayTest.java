package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static dev.olympus.server.LegRelay.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

class LegRelayTest {
    @Test void aLegThatGainedGroundIsWalkedIntoAndResetsTheBooks() {
        assertEquals(GAINED, LegRelay.judge(20, Double.POSITIVE_INFINITY, 0, false));
        assertEquals(GAINED, LegRelay.judge(20, 20.6, 2, false));
        assertEquals(GAINED, LegRelay.judge(20, 20.6, 1, true));
    }

    @Test void aDetourMayContinueUntilTheLookThatWouldMarkAPocket() {
        // Walking around a wall first takes the walker further from the goal.
        assertEquals(CONTINUE, LegRelay.judge(22, 20, 0, false));
        assertEquals(CONTINUE, LegRelay.judge(22, 20, 1, false));
        // The third look without gain marks the patch as a pocket. That look is taken standing still.
        assertEquals(LOOK, LegRelay.judge(22, 20, 2, false));
        // Too small a gain is no gain.
        assertEquals(CONTINUE, LegRelay.judge(19.6, 20, 0, false));
    }

    @Test void aTimberTripStopsBeforeItWouldOpenALeafStep() {
        assertEquals(CONTINUE, LegRelay.judge(22, 20, 0, true));
        assertEquals(LOOK, LegRelay.judge(22, 20, 1, true));
    }

    @Test void unknownDistancesAlwaysLook() {
        assertEquals(LOOK, LegRelay.judge(Double.NaN, 20, 0, false));
        assertEquals(LOOK, LegRelay.judge(Double.POSITIVE_INFINITY, 20, 0, false));
        assertEquals(LOOK, LegRelay.judge(-1, 20, 0, false));
        assertEquals(LOOK, LegRelay.judge(10, Double.NaN, 0, false));
        assertEquals(LOOK, LegRelay.judge(10, 20, -1, false));
    }
}
