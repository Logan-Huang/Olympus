package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CrewLackTest {
    private final CrewLack crew = new CrewLack();

    private boolean without(List<Map<String, Integer>> packs, int now) {
        return crew.without("glass", now, () -> packs.stream().anyMatch(held -> held.getOrDefault("glass", 0) > 0));
    }

    @Test void tenBuildersDoNotWaitForThePaneInTheFurnace() {
        var packs = Collections.nCopies(10, Map.of("spruce_log", 7));
        for (int now = 1_000; now < 1_000 + CrewLack.AFTER; now += 10) assertFalse(without(packs, now));
        assertTrue(without(packs, 1_000 + CrewLack.AFTER));
        assertTrue(CrewLack.passes(true, false, false));
    }

    @Test void aPaneInAPackComesFirst() {
        var packs = new ArrayList<Map<String, Integer>>(Collections.nCopies(9, Map.of("spruce_log", 7)));
        packs.add(Map.of("glass", 1));
        for (int now = 0; now <= 2_000; now += 10) assertFalse(without(packs, now));
        assertFalse(CrewLack.passes(false, false, false));
    }

    @Test void aCellThatWouldBeClosedWaitsForItsBlock() {
        assertFalse(CrewLack.passes(true, false, true));
        // So do doors, liquids and foundations.
        assertFalse(CrewLack.passes(true, true, false));
    }

    @Test void theWaitStartsAnewWhenThePaneCameAndWent() {
        List<Map<String, Integer>> none = List.of(Map.of()), one = List.of(Map.of("glass", 1));
        for (int now = 0; now <= CrewLack.AFTER; now += 40) without(none, now);
        assertTrue(without(none, 240));
        assertFalse(without(one, 280));
        assertFalse(without(none, 320));
        assertFalse(without(none, 480));
        assertTrue(without(none, 520));
        // Nobody asked for a long time. What was true then says nothing now.
        assertFalse(without(none, 5_000));
    }

    @Test void thePacksAreReadOnceInTwoSeconds() {
        int[] reads = {0};
        for (int now = 0; now < 400; now++) crew.without("glass", now, () -> { reads[0]++; return false; });
        assertEquals(400 / CrewLack.AGAIN, reads[0]);
    }

    @Test void theWallOpensOverACellThatNobodyReachesAndNotOverAndOver() {
        assertFalse(CrewLack.reopens(CrewLack.MISSES - 1, 0, 5_000), "one more way round may do");
        assertTrue(CrewLack.reopens(CrewLack.MISSES, 0, 5_000));
        int until = 5_000 + CrewLack.REOPEN;
        assertFalse(CrewLack.reopens(9, until, until - 1), "the piece has this long to go in");
        assertTrue(CrewLack.reopens(9, until, until), "and no house stands still for good because it did not");
    }
}
