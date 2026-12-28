package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SoughtTest {
    private static final int CREW = 24;
    private final Sought sought = new Sought();

    /** How many may be out for birch, or null where nothing limits them. */
    private Integer birch(Set<String> out, int now) { return sought.most(out, CREW, now).get("birch_log"); }

    private Integer sand(int crew, int now) { return sought.most(Set.of("sand"), crew, now).get("sand"); }

    @Test void whatNobodyFindsForAMinuteTakesOneHead() {
        sought.out("birch_log", false, 100);
        sought.out("birch_log", false, 700);
        assertNull(birch(Set.of("birch_log"), 1299));
        assertEquals(1, birch(Set.of("birch_log"), 1300));
        // One has some, and the others may go there again.
        sought.out("birch_log", true, 1400);
        assertNull(birch(Set.of("birch_log"), 1400));
    }

    @Test void whatWasNotFoundStaysSoUntilSomebodyHasSome() {
        sought.out("birch_log", false, 0);
        assertEquals(1, birch(Set.of(), 1200), "also when the last one has come home");
        assertEquals(1, birch(Set.of("birch_log"), 6000));
    }

    @Test void aShortLookAroundIsForgotten() {
        sought.out("birch_log", false, 0);
        assertNull(birch(Set.of(), 600));
        sought.out("birch_log", false, 5000);
        assertNull(birch(Set.of("birch_log"), 5600));
    }

    @Test void noMoreThanTwoLookForSandUntilSomebodyHasSome() {
        assertEquals(Map.of("sand", 2, "red_sand", 2, "clay_ball", 2, "gravel", 2), sought.most(Set.of(), CREW, 0));
        sought.out("sand", false, 100);
        assertEquals(2, sand(CREW, 100));
        assertEquals(2, sand(CREW, 9000));
        // A report alone sends nobody after them. The place may be on a rock or under water.
        sought.out("sand", true, 9100);
        assertEquals(2, sand(CREW, 9100));
        sought.has(Set.of("sand", "oak_log"));
        assertNull(sand(CREW, 9200));
        assertEquals(2, sought.most(Set.of(), CREW, 9200).get("gravel"));
    }

    @Test void aSmallCrewKeepsOneOutForSand() {
        sought.out("sand", false, 0);
        assertEquals(2, sand(3, 1199));
        assertEquals(1, sand(3, 1200));
        assertEquals(1, sand(15, 1200));
        assertEquals(2, sand(16, 1200));
    }

    @Test void anEmptyBedIsLookedForLikeTheFirst() {
        sought.has(Set.of("sand"));
        sought.out("sand", false, 1000);
        assertNull(sand(CREW, 2199));
        assertEquals(2, sand(CREW, 2200));
    }
}
