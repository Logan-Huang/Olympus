package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LandMapTest {
    private final LandMap land = new LandMap();

    @Test void theGroundUnderACrownIsWhereSomebodySawIt() {
        land.seen(9, 70, -3, "grass_block");
        land.seen(9, 68, -3, "stone");
        land.seen(8, 72, -4, "dirt");
        assertEquals(73, land.under(8, -4, 78), "Feet stand on top of it");
        assertEquals(73, land.under(11, -1, 78), "As high as the highest close by where nobody has looked");
        assertEquals(DistrictLayout.UNKNOWN, land.under(12, -3, 78), "Nobody has seen anything there");
    }

    @Test void leavesAndWhatSomebodyHasBuiltAreNoGround() {
        land.seen(0, 75, 0, "oak_leaves");
        land.seen(0, 71, 0, "oak_planks");
        land.seen(0, 63, 0, "water");
        assertEquals(DistrictLayout.UNKNOWN, land.under(0, 0, 78));
    }

    @Test void aCaveUnderTheWoodIsNoGround() {
        land.seen(0, 40, 0, "stone");
        assertEquals(DistrictLayout.UNKNOWN, land.under(0, 0, 78));
        // Whoever comes by above it sees the real one.
        land.seen(1, 69, 1, "grass_block");
        assertEquals(70, land.under(0, 0, 78));
    }

    @Test void nothingOverTheCrownIsUnderIt() {
        land.seen(0, 90, 0, "stone");
        assertEquals(DistrictLayout.UNKNOWN, land.under(1, 0, 78));
    }
}
