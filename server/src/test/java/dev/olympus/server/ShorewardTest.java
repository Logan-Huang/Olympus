package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ShorewardTest {
    private static final UUID SOMEBODY = new UUID(0, 1);

    private static Footpaths walked(int... xz) {
        var paths = new Footpaths();
        for (int i = 0; i < xz.length; i += 2) paths.step(new UUID(1, i), xz[i], 63, xz[i + 1]);
        return paths;
    }

    private static Shoreward of(Footpaths paths, int[] asked) {
        return new Shoreward((x, z, not) -> {
            asked[0]++;
            return paths.nearest(x, z, 63, Shoreward.FAR, not);
        });
    }

    @Test void theNearestShoreAndOneQuestion() {
        var asked = new int[1];
        var shoreward = of(walked(40, 0, -60, 0), asked);
        double x = 0.5;
        for (int tick = 0; tick < 300; tick++) {
            assertEquals(40, shoreward.toward(x, 0.5).x());
            x += 0.1;
        }
        assertEquals(1, asked[0]);
    }

    @Test void anotherOneWhenItComesNoNearer() {
        var asked = new int[1];
        // Two places side by side behind the same rock, and one on the other side of the lake.
        var shoreward = of(walked(20, 0, 20, 3, -50, 0), asked);
        assertEquals(20, shoreward.toward(0, 0).x());
        var seen = new ArrayList<Integer>();
        for (int tick = 0; tick < 100; tick++) seen.add(shoreward.toward(0, 0).x());
        assertEquals(-50, seen.getLast());
        assertEquals(2, asked[0]);
    }

    @Test void nobodyKnowsAShore() {
        var asked = new int[1];
        var shoreward = of(walked(200, 0), asked);
        for (int tick = 0; tick < 100; tick++) assertNull(shoreward.toward(0, 0));
        assertEquals(1, asked[0], "One question is enough.");
    }

    @Test void aPlaceAtAnotherHeightIsNoShore() {
        var paths = new Footpaths();
        paths.step(SOMEBODY, 5, 66, 0);
        assertNull(paths.nearest(0, 0, 63, Shoreward.FAR, at -> false));
        assertNotNull(paths.nearest(0, 0, 66, Shoreward.FAR, at -> false));
    }

    @Test void aNewSearchForABankOnlySomeWayOn() {
        assertFalse(WaterCrossing.Exits.passed(2, 3));
        assertTrue(WaterCrossing.Exits.passed(5, 5));
    }
}
