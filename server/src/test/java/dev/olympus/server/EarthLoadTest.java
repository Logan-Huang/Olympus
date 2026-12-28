package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EarthLoadTest {
    /** Rays that get further than two blocks: a few along a gully of one block width, half of them and more on a slope. */
    private static final int GULLY = 24, SLOPE = 72;

    @Test void fromAGullyTheNextLookIsUpAtTheSite() {
        assertEquals(64, EarthLoad.lookout(59, 64, GULLY, false));
        assertEquals(64, EarthLoad.lookout(61, 64, 0, false));
        // Two below, on the way out, a goal at this height is still inside the ground.
        assertEquals(64, EarthLoad.lookout(62, 64, GULLY, false));
    }

    @Test void fromTheRoofTheNextLookIsDownInTheYard() {
        // On a column in front of the wall, eleven over the ground. All the corners it went to were in the air.
        assertEquals(64, EarthLoad.lookout(75, 64, SLOPE, true));
        assertEquals(64, EarthLoad.lookout(68, 64, 0, true));
        assertEquals(67, EarthLoad.lookout(67, 64, SLOPE, true), "a bank beside the house");
        assertEquals(75, EarthLoad.lookout(75, 64, SLOPE, false), "a hill");
        assertEquals(64, EarthLoad.lookout(59, 64, GULLY, true), "and up from a gully as before");
    }

    @Test void onOpenGroundItStaysAtTheHeightOfTheBuilder() {
        assertEquals(59, EarthLoad.lookout(59, 64, SLOPE, false), "The valley below the house");
        assertEquals(70, EarthLoad.lookout(70, 64, SLOPE, false));
        assertEquals(70, EarthLoad.lookout(70, 64, 0, false), "A shaft up on the hill has its rim at this height or over it");
        assertEquals(63, EarthLoad.lookout(63, 64, SLOPE, false));
    }

    @Test void aWalkForEarthEndsWhenTheWayIsMuchLongerThanItLooked() {
        assertEquals(160, EarthLoad.patience(5));
        assertEquals(568, EarthLoad.patience(39), "it took 1,513 and did not get there");
        assertEquals(244, EarthLoad.patience(12), "it took 764");
    }
}
