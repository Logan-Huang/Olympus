package dev.olympus.server;

import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtHomeTest {
    private static final String LOG = "oak_log", BOARD = "oak_planks", STONE = "cobblestone";
    private static final SchematicMaterials.Routes WAYS = SchematicMaterials.routes(List.of(new SchematicMaterials.Recipe("planks", SchematicMaterials.Kind.CRAFT, BOARD, 4, 0, 0, List.of(List.of(LOG)))),
            SchematicPlan.SOURCES, SchematicPlan.SKILLS);

    private static AtHome box(int due, int left) { return new AtHome(due == 0 ? Map.of() : Map.of(LOG, due), left == 0 ? Map.of() : Map.of(LOG, left)); }

    /** What the next of 25 goes for. The same goods count as on their way, as at the site. */
    private static Load next(Map<String, Integer> bill, Map<String, Integer> packs, AtHome home) {
        var coming = home.covers();
        var stock = new SupplyPlan.Stock(packs, packs, Map.of(), coming, coming, 0, Map.of(), 0, 0, Map.of(), Map.of(), 0, List.of(), home);
        return new SupplyPlan(Map.of(), bill, bill, stock, 25, WAYS, LOG).next(Map.of(), load -> true);
    }

    private static final Map<String, Integer> OPEN = Map.of(LOG, 208);

    /** Three are out for 205 of the last 208 logs, and 156 more lie there. Six went to the trees beside that and brought fifty. */
    @Test void nobodyGoesToTheTreesForWhatLiesInTheBox() {
        assertEquals(Work.GATHER, next(OPEN, Map.of(), AtHome.NONE).work(), "without a box somebody goes");
        assertNull(next(OPEN, Map.of(), box(205, 156)));
        assertNull(next(OPEN, Map.of(), box(0, 361)), "nor before the first visitor has left");
        assertNull(next(Map.of(BOARD, 600), Map.of(), box(64, 120)), "boards are made of them");
    }

    /** Fifteen of 25 have nothing to do and the wall waits for logs. Then everybody goes to a tree, but not for logs that only have to be carried over. */
    @Test void noCrowdLeavesForWhatLiesInTheBox() {
        assertEquals(LOG, crowd(AtHome.NONE).item(), "without a box everybody goes");
        assertNull(crowd(box(0, 64)));
        assertNull(crowd(box(64, 0)), "a visitor brings them");
    }

    private static Load crowd(AtHome home) {
        var coming = home.covers();
        var stock = new SupplyPlan.Stock(Map.of(), Map.of(), Map.of(), coming, coming, 0, Map.of(LOG, 9), 0, 0, Map.of(LOG, new SupplyPlan.Sent(9, 8)), Map.of(), 0, List.of(), Map.of(LOG, 12), 15, home);
        return new SupplyPlan(Map.of(LOG, 8), Map.of(LOG, 8), Map.of(LOG, 8), stock, 25, WAYS, LOG).next(Map.of(), load -> true);
    }

    @Test void aVisitorCountsWhenHeLeavesTheBoxEmpty() {
        assertNull(next(Map.of(LOG, 60), Map.of(), box(64, 0)));
        assertEquals(LOG, next(Map.of(LOG, 120), Map.of(), box(64, 0)).item(), "but only for what he brings");
    }

    @Test void whatTheBoxLacksComesFromTheTrees() {
        var load = next(OPEN, Map.of(), box(64, 100));
        assertEquals(LOG, load.item());
        assertTrue(load.count() <= 44, "44 are missing: " + load);
        assertNull(next(OPEN, Map.of(LOG, 44), box(64, 100)), "the packs count as before");
    }

    /** The way decides, and how much one brings on it. The Depot of that lodge stands 65 blocks from the site. */
    @Test void aTreeAtTheSiteIsNearerThanAFarBox() {
        assertFalse(AtHome.nearer(20, 120, 4));
        assertFalse(AtHome.nearer(24, 120, 4));
        assertTrue(AtHome.nearer(208, 120, 4), "four walks against nine trips and 208 logs to fell");
        assertTrue(AtHome.nearer(208, 65, 4));
        assertFalse(AtHome.nearer(6, 65, 4), "one tree");
        assertTrue(AtHome.nearer(24, 20, 4));
        assertTrue(AtHome.nearer(6, 120, null), "nobody has seen a tree");
        // Then the box does not count, and somebody goes to the tree. What is on its way from there counts all the same.
        assertEquals(LOG, next(Map.of(LOG, 24), Map.of(), box(0, 0)).item());
        assertNull(next(Map.of(LOG, 24), Map.of(), box(24, 0)));
    }

    private static SupplyPlan stones(int due, AtHome home) {
        var coming = home.covers();
        var bill = Map.of(STONE, due);
        return new SupplyPlan(Map.of(), bill, bill, new SupplyPlan.Stock(Map.of(), Map.of(), Map.of(), coming, coming, 0, Map.of(), 0, 0, Map.of(), Map.of(), 0, List.of(), home), 25, WAYS, LOG);
    }

    /** At s09-idle-stockall 330 were due and 310 lay in the box. Two were sent off for 64 each, and the bill asked for more heads at the rock. */
    @Test void nobodyDigsForStonesThatLieInTheBox() {
        assertEquals(STONE, stones(330, AtHome.NONE).next(Map.of(), load -> true).item());
        var box = new AtHome(Map.of(), Map.of(STONE, 310));
        assertEquals(20, stones(330, box).next(Map.of(), load -> true).count(), "only the rest");
        assertEquals(1, stones(330, box).rockHeads(), "and one goes for that");
        assertNull(stones(300, box).next(Map.of(), load -> true));
        assertEquals(0, stones(300, box).rockHeads());
        assertTrue(stones(300, box).quarried(0), "nor for a single cell");
        assertNull(stones(120, new AtHome(Map.of(STONE, 128), Map.of())).next(Map.of(), load -> true), "somebody brings them");
    }

    /** One is out for 64 and gets no nearer to the box, 64 more are missing, and that is what somebody has to be sent for. */
    @Test void aLoadWhoseCarrierIsStuckCountsOnce() {
        for (String item : List.of(LOG, STONE)) {
            var lies = Map.of(item, 64);
            var stuck = AtHome.of(lies, List.of(new AtHome.Visitor(lies, true)));
            assertEquals(new AtHome(Map.of(), lies), stuck, "in the box for the next one, and with nobody on the way");
            assertEquals(new AtHome(lies, Map.of()), AtHome.of(lies, List.of(new AtHome.Visitor(lies, false))), "who gets on brings it");
            var load = item.equals(LOG) ? next(Map.of(LOG, 128), Map.of(), stuck) : stones(128, stuck).next(Map.of(), one -> true);
            assertEquals(item, load.item());
            assertTrue(load.count() <= 64, "no more than what is missing: " + load);
            assertNull(item.equals(LOG) ? next(Map.of(LOG, 64), Map.of(), stuck) : stones(64, stuck).next(Map.of(), one -> true), "the box has all of it");
        }
    }

    @Test void whatOneOfTwoLeavesIsForTheNext() {
        var home = AtHome.of(Map.of(LOG, 200, BOARD, 30), List.of(new AtHome.Visitor(Map.of(LOG, 64), false), new AtHome.Visitor(Map.of(LOG, 64, BOARD, 30), true)));
        assertEquals(Map.of(LOG, 64), home.due());
        assertEquals(Map.of(LOG, 136, BOARD, 30), home.left());
        assertEquals(Map.of(), home.shut().left());
    }
}
