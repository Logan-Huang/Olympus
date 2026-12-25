package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EarthLoadTest {
    /** Rays that get further than two blocks: a few along a gully of one block width, half of them and more on a slope. */
    private static final int GULLY = 24, SLOPE = 72;

    @Test void fromAGullyTheNextLookIsUpAtTheSite() {
        assertEquals(64, EarthLoad.lookout(59, 64, GULLY));
        assertEquals(64, EarthLoad.lookout(61, 64, 0));
        // Two below, on the way out, a goal at this height is still inside the ground.
        assertEquals(64, EarthLoad.lookout(62, 64, GULLY));
    }

    @Test void onOpenGroundItStaysAtTheHeightOfTheBuilder() {
        assertEquals(59, EarthLoad.lookout(59, 64, SLOPE), "The valley below the house");
        assertEquals(70, EarthLoad.lookout(70, 64, SLOPE));
        assertEquals(70, EarthLoad.lookout(70, 64, 0), "A shaft up on the hill has its rim at this height or over it");
        assertEquals(63, EarthLoad.lookout(63, 64, SLOPE));
    }
}
