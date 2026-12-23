package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TreasureFindsTest {
    @Test void chunkOffsetIsNineOnBothSidesOfZero() {
        assertEquals(9, TreasureSite.column(0));
        assertEquals(9, TreasureSite.column(15));
        assertEquals(25, TreasureSite.column(16));
        assertEquals(-7, TreasureSite.column(-1));
        assertEquals(-7, TreasureSite.column(-16));
        assertEquals(-23, TreasureSite.column(-17));
    }

    @Test void ignoreDistantWaterHighCliffsAndSubmergedSand() {
        assertTrue(TreasureSite.coast(0, 14 * 14));
        assertTrue(TreasureSite.coast(4, 10 * 10 + 4 * 4));
        assertFalse(TreasureSite.coast(0, 15 * 15));
        assertFalse(TreasureSite.coast(5, 25));
        assertFalse(TreasureSite.coast(-1, 1));
    }

    @Test void waterAndTheMinedStepConsumeDifferentAmountsOfReach() {
        assertEquals(1, TreasureSite.maxDepth(true, false));
        assertEquals(1, TreasureSite.maxDepth(true, true));
        assertEquals(2, TreasureSite.maxDepth(false, false));
        assertEquals(3, TreasureSite.maxDepth(false, true));
    }
}
