package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LiveTerrainTest {
    /** Eight ninths of a block, as a pond stands in the world. */
    private static final double WATER = 8 / 9.0;

    /** At a height of 64 beside a pond at 62 the look ended at 62.995, above the water at 62.889, and the crew dug its pit into it. */
    @Test void everyPassMeetsWaterAsWellAsGround() {
        for (int pass = 0; pass < 3; pass++) {
            double top = Math.ceil(LiveTerrain.height(pass));
            assertTrue(LiveTerrain.height(pass) < top - 1 + WATER, "above the water in pass " + pass);
            assertTrue(LiveTerrain.height(pass) > top - 0.5, "too deep in pass " + pass);
        }
    }

    @Test void thePassesLookAtThreeHeights() {
        assertTrue(LiveTerrain.height(0) < 0 && LiveTerrain.height(1) < -1 && LiveTerrain.height(2) > 0);
    }
}
