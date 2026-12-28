package dev.olympus.server;

import dev.olympus.server.Heads.Raw;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers are those of the lodge of the 25th: 442 logs, 202 stones and 96 sand for a house, and a crew of twenty-five. */
class HeadsTest {
    private static final int ANY = Integer.MAX_VALUE;
    private static Raw logs(int missing, int heads) { return new Raw("oak_log", missing, 140, heads, ANY, false); }
    private static Raw rock(int missing, int heads, int most) { return new Raw("cobblestone", missing, 95, heads, most, true); }
    private static Raw sand(int missing, int heads, int most) { return new Raw("sand", missing, 65, heads, most, true); }

    @Test void theCrewSetsOutByTheWork() {
        assertEquals(Map.of("oak_log", 18, "cobblestone", 6, "sand", 1), Heads.share(List.of(logs(402, 0), rock(202, 0, ANY), sand(96, 0, ANY)), 25));
        // One new pit at a time.
        assertEquals(1, Heads.share(List.of(logs(402, 0), rock(202, 0, 1), sand(96, 0, ANY)), 25).get("cobblestone"));
        assertEquals(Map.of("oak_log", 1), Heads.share(List.of(new Raw("oak_log", 6, 140, 0, 1, false)), 25), "nobody goes where there is no place");
        assertEquals(Map.of(), Heads.share(List.of(), 25));
    }

    @Test void whatBurnsGetsItsFirstHeadBeforeTheOthersGetTheirThird() {
        assertEquals("sand", Heads.order(List.of(logs(150, 0), sand(12, 0, ANY))).getFirst());
        assertEquals("oak_log", Heads.order(List.of(logs(150, 5), sand(12, 1, ANY))).getFirst());
    }

    @Test void atTick2400TheNextOneGoesForStone() {
        // Twenty-one were out for wood. Nine of them had some. One was out for stone.
        assertEquals(List.of("cobblestone", "oak_log", "sand"), Heads.order(List.of(logs(402, 9), rock(202, 1, ANY), sand(96, 1, ANY))));
    }

    @Test void atTick5400EightOrdersForStoneWithoutAStoneDoNotCount() {
        for (int since : new int[] {2466, 1178, 2416, 2012, 2487, 1227, 1324, 1244}) assertFalse(Heads.counts(0, since, -1, 2 * StonePit.FAR), "" + since);
        assertEquals(List.of("cobblestone", "oak_log", "sand"), Heads.order(List.of(logs(314, 7), rock(176, 0, ANY), sand(96, 3, ANY))));
    }

    @Test void atTick7800OneLooksForTheSandThatNobodyFinds() {
        assertEquals(List.of("cobblestone", "oak_log"), Heads.order(List.of(logs(165, 6), rock(156, 3, ANY), sand(96, 1, 1))));
        assertEquals("oak_log", Heads.order(List.of(logs(165, 6), rock(156, 4, ANY), sand(96, 1, 1))).getFirst());
    }

    @Test void whoCounts() {
        assertTrue(Heads.counts(1, 5000, 4000, 80), "whoever has some");
        assertTrue(Heads.counts(0, 2000, 600, 80));
        assertFalse(Heads.counts(0, 2000, 601, 80), "half a minute at the place without a piece");
        assertTrue(Heads.counts(0, 800, -1, 80));
        assertFalse(Heads.counts(0, 801, -1, 80), "twice the way and not there yet");
        assertTrue(Heads.counts(0, 1200, -1, -1));
        assertFalse(Heads.counts(0, 1201, -1, -1), "a look around");
    }

    @Test void theBillWaitsForWhoeverWalksToAKnownPlace() {
        assertTrue(Heads.promises(0, 400, 400, -1, -1));
        assertFalse(Heads.promises(0, 401, 401, -1, -1), "nobody has seen any");
        assertTrue(Heads.promises(0, 800, 800, -1, 80), "a hundred ticks for twenty blocks, twice");
        assertFalse(Heads.promises(0, 801, 801, -1, 80));
        assertTrue(Heads.promises(0, 1100, 1100, 300, 80));
        assertFalse(Heads.promises(0, 1500, 1500, 601, 80), "there is none");
        assertFalse(Heads.promises(5, 401, 1500, 900, 80), "it had some and got no more");
    }

    @Test void whatNobodyFindsGetsOneHead() {
        var sought = new Sought();
        sought.out("birch_log", false, 1000);
        assertNull(most(sought, Set.of("birch_log"), 2199));
        assertEquals(1, most(sought, Set.of("birch_log"), 2200));
        sought.out("birch_log", false, 2300);
        assertEquals(1, most(sought, Set.of(), 9000), "nobody has found any since");
        sought.out("birch_log", true, 9100);
        assertNull(most(sought, Set.of("birch_log"), 9200));
        // The house needed none for a while. That is no search in vain.
        assertNull(most(sought, Set.of(), 9300));
        sought.out("birch_log", false, 20000);
        assertNull(most(sought, Set.of("birch_log"), 20100));
    }

    private static Integer most(Sought sought, Set<String> out, int now) { return sought.most(out, 24, now).get("birch_log"); }
}
