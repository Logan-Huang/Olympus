package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NightPlanTest {
    @Test void nobodyWithoutAShieldWaitsForTheNightInTheOpen() {
        assertTrue(NightPlan.digsIn(true, false, 0, false), "a helper with only an axe");
        assertTrue(NightPlan.digsIn(false, false, 0, true), "a miner who came back with nothing");
        assertFalse(NightPlan.digsIn(true, false, 0, true), "a miner with a sword goes back below ground");
        assertFalse(NightPlan.digsIn(true, true, 0, false));
        assertFalse(NightPlan.digsIn(false, true, 0, true));
        assertFalse(NightPlan.digsIn(true, false, 15, false));
    }

    @Test void onlyWorkAwayFromTheWallsWaits() {
        assertTrue(NightPlan.outing("gather"));
        assertTrue(NightPlan.outing("forage"));
        assertTrue(NightPlan.outing("garden"));
        assertFalse(NightPlan.outing("craft"));
        assertFalse(NightPlan.outing("place"));
        assertFalse(NightPlan.outing("prospect"));
    }
}
