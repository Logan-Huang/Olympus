package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Stock;
import dev.olympus.server.SupplyPlan.Work;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import org.junit.jupiter.api.Test;

/** The lodge of the 25th at 866 of 1,240 blocks: all 96 panes open in front, no sand anywhere near, and the logs of the roof behind them. */
class NextBlocksTest {
    private static final List<Recipe> BOOK = List.of(
            new Recipe("planks", Kind.CRAFT, "oak_planks", 4, 0, 0, List.of(List.of("oak_log"))),
            new Recipe("glass", Kind.SMELT, "glass", 1, 0, 0, List.of(List.of("sand"))));
    private static final SchematicMaterials.Routes WAYS = SchematicMaterials.routes(BOOK, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
    private static final Map<String, Integer> ALL = Map.of("glass", 96, "oak_log", 20, "oak_planks", 24);

    /** The open blocks one after the other, as the site walks through them. */
    private static Map<String, Integer> next(Map<String, Integer> here) { return next(here, ALL, t -> true); }

    private static Map<String, Integer> next(Map<String, Integer> here, Map<String, Integer> all, IntPredicate open) {
        var next = new NextBlocks(here, open);
        int t = 0;
        for (var item : List.of("glass", "oak_log", "oak_planks")) for (int i = 0; i < all.getOrDefault(item, 0); i++) next.offer(t++, item, 1);
        return next.bill();
    }

    private static SupplyPlan plan(Map<String, Integer> next, Map<String, Integer> here, Map<String, Integer> packs) {
        return new SupplyPlan(next, ALL, ALL, new Stock(here, packs, Map.of(), Map.of("sand", 16), Map.of(), 0, Map.of("sand", 5), 0), 25, WAYS, "oak_log");
    }

    @Test void panesThatNobodyHasLeaveRoomForTheRoofBehindThem() {
        // Eight places are left at the end. They go to the panes, which come first in the plan.
        assertEquals(Map.of("glass", 24, "oak_log", 16, "oak_planks", 24), next(Map.of("oak_planks", 61)));
    }

    @Test void aHouseWithOneKindInFrontSendsForAsManyAsBefore() {
        assertEquals(Map.of("oak_log", 64), next(Map.of(), Map.of("oak_log", 200), t -> true));
        assertEquals(Map.of("oak_log", 20), next(Map.of(), Map.of("oak_log", 20), t -> true));
    }

    @Test void noCellIsLookedAtTwice() {
        var looks = new HashMap<Integer, Integer>();
        var bill = next(Map.of(), Map.of("glass", 96, "oak_log", 300), t -> { looks.merge(t, 1, Integer::sum); return t % 4 == 0; });
        assertEquals(64, bill.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(Set.of(1), new HashSet<>(looks.values()));
        assertFalse(looks.containsKey(395));
    }

    @Test void whatIsAtTheSiteTakesAsManyPlacesAsBefore() {
        assertEquals(Map.of("glass", 64), next(Map.of("glass", 96, "oak_log", 20)));
        // Eight panes for ninety-six windows: those eight, and what somebody could bring at once.
        assertEquals(8 + NextBlocks.MORE, next(Map.of("glass", 8, "oak_planks", 40), Map.of("glass", 96, "oak_log", 20, "oak_planks", 40), t -> true).get("glass"));
    }

    @Test void whoeverHasLogsForTheRoofHasWorkAtTheSite() {
        var pack = Map.of("oak_log", 40, "oak_planks", 40);
        assertEquals(0, plan(Map.of("glass", 64), pack, pack).layable(pack));
        // Twenty logs and twenty-four boards.
        assertEquals(44, plan(next(pack), pack, pack).layable(pack));
    }

    @Test void emptyHandsBringTheLogsAtOnce() {
        var here = Map.of("oak_planks", 61);
        // With nothing but panes on the bill nobody comes straight back with logs, whatever the first one goes for.
        assertFalse(plan(Map.of("glass", 64), here, here).next(Map.of(), l -> true).quick());
        var load = plan(next(here), here, here).next(Map.of(), l -> true);
        assertEquals("oak_log", load.item());
        assertTrue(load.quick());
    }

    /** The packs at the site, and that of a scout for sand far away as far as it counts. */
    private static Map<String, Integer> with(Map<String, Integer> here, Map<String, Integer> scout, String awayFor) {
        var packs = new HashMap<>(here);
        scout.forEach((item, count) -> { if (CrewStock.counts(item, awayFor)) packs.merge(item, count, Integer::sum); });
        return packs;
    }

    @Test void logsThatWentAlongForSandAreFetchedAnew() {
        Map<String, Integer> here = Map.of("oak_planks", 61), scout = Map.of("oak_log", 40, "oak_planks", 40, "sand", 3);
        // Counted as if they were here, they cover the roof, and only sand is left to bring.
        var before = plan(next(here), here, with(here, scout, null));
        assertEquals(new Load(Work.GATHER, "sand", 16), before.next(Map.of(), l -> true));
        assertNull(before.next(Map.of(), l -> !l.item().equals("sand")));
        var packs = with(here, scout, "sand");
        assertEquals(Map.of("oak_planks", 61, "sand", 3), packs);
        assertEquals("oak_log", plan(next(here), here, packs).next(Map.of(), l -> true).item());
        // On the way back it brings them, too.
        assertEquals(101, with(here, scout, null).get("oak_planks"));
    }
}
