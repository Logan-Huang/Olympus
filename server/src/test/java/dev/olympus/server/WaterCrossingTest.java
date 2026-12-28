package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterCrossingTest {
    /** The water is the block at 62. Ground flush with it is at 63, and the next one up at 64 is out of reach for whoever swims. */
    @Test void aSwimmerGetsUpOnTheLowBankAndNotOnTheHighOne() {
        assertTrue(WaterCrossing.climbs(63, 62));
        assertTrue(WaterCrossing.climbs(63.5, 62), "a slab on the low bank");
        assertFalse(WaterCrossing.climbs(64, 62));
        assertFalse(WaterCrossing.climbs(65, 62));
    }

    @Test void outOfTheWaterEveryStepIsAsBefore() { assertTrue(WaterCrossing.climbs(64, Integer.MIN_VALUE)); }
}
