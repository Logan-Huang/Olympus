package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SplitPaneStockTest {
    @Test void unavailableDonorDoesNotSendAnUnfitWorkerOutsideForSand() {
        var pack = Map.of("glass", 4, "coal", 1);
        boolean ready = SchematicSupply.fieldReady(8, 14, false);
        assertFalse(ready);
        assertFalse(PaneBatch.needsYardExit(pack, false, false, ready));
        assertFalse(PaneBatch.needsYardExit(Map.of(), false, false, ready));
        assertTrue(PaneBatch.needsYardExit(pack, false, false, SchematicSupply.fieldReady(20, 14, false)));
        assertTrue(PaneBatch.needsYardExit(pack, false, true, ready));
    }

    @Test void aBenchOrFurnaceCanStillNeedTheYardWhenScoutingIsUnsafe() {
        assertTrue(PaneBatch.needsYardExit(Map.of("glass", 6), true, false, false));
        for (String sand : List.of("sand", "red_sand"))
            assertTrue(PaneBatch.needsYardExit(Map.of("glass", 4, sand, 2), false, false, false));
    }

    @Test void twoStairCarriersCoverTheGlassBillButNeitherCanMakePanesAlone() {
        String stairs = "cobbled_deepslate_stairs";
        var bill = Map.of("glass_pane", 4, stairs, 19);
        var first = Map.of("glass", 4, stairs, 19);
        var second = Map.of("glass", 2, stairs, 32);
        var total = Map.of("glass", 6, stairs, 51);
        var stock = new SupplyPlan.Stock(total, total, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var plan = new SupplyPlan(bill, bill, bill, stock, 2, routes, null);

        assertTrue(plan.gather().isEmpty());
        assertEquals(0, plan.smelting("glass"));
        assertEquals(0, CrewStock.inputs(bill, total).glass());
        for (var pack : List.of(first, second)) {
            assertEquals(19, plan.layable(pack));
            assertNull(plan.next(pack, load -> load.work() == SupplyPlan.Work.CRAFT));
        }

        // Only a completed handoff can turn the crew's six glass into a payable recipe.
        assertTrue(PaneBatch.needed(bill, 0));
        var batch = PaneBatch.split(Map.of("first", first.get("glass"), "second", second.get("glass")));
        assertEquals(new PaneBatch<>("first", "second", 2), batch);
        int missing = batch.missing();
        assertEquals(CrewStock.inputs(bill, first).glass(), missing);
        var donor = new CrewStock.Hand<>("second", true, 0, 0, false, second.get("glass"),
                CrewStock.HOLD + 1, CrewStock.Promise.NONE, 0, 0);
        assertNull(CrewStock.donor(List.of(donor), missing, CrewStock.YARD, hand -> false));
        assertEquals(donor, CrewStock.donor(List.of(donor), missing, CrewStock.YARD, hand -> true));
        var partial = Map.of("glass", first.get("glass") + 1, stairs, first.get(stairs));
        assertNull(plan.next(partial, load -> load.work() == SupplyPlan.Work.CRAFT));
        var received = Map.of("glass", first.get("glass") + missing, stairs, first.get(stairs));
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "glass_pane", 16), plan.next(received, load -> true));
    }

    @Test void oneReceiverEvenWithEqualPacksAndSeveralPossibleDonors() {
        var crew = new LinkedHashMap<String, Integer>();
        crew.put("empty", 0);
        crew.put("first", 3);
        crew.put("second", 3);
        crew.put("third", 3);
        assertEquals(new PaneBatch<>("first", "second", 3), PaneBatch.split(crew));
        crew.put("third", 5);
        assertEquals(new PaneBatch<>("third", "first", 1), PaneBatch.split(crew));
    }

    @Test void neverPoolDirectGlassOrCompeteWithCoveredPanes() {
        assertFalse(PaneBatch.needed(Map.of("glass_pane", 4, "glass", 1), 0));
        assertFalse(PaneBatch.needed(Map.of("glass_pane", 4), 4));
        assertFalse(PaneBatch.needed(Map.of("glass_pane", 0), 0));
        assertFalse(PaneBatch.needed(Map.of("white_stained_glass_pane", 4), 0));
        assertTrue(PaneBatch.needed(Map.of("glass_pane", 4, "glass", 0), 0));
    }

    @Test void aSingleRealHandoffMustFinishTheBatch() {
        assertNull(PaneBatch.split(Map.of("first", 4, "second", 1, "third", 1)));
        assertNull(PaneBatch.split(Map.of("first", 5)));
        assertNull(PaneBatch.split(Map.of("first", 6, "second", 4, "third", 2)));
        assertEquals(new PaneBatch<>("first", "second", 2), PaneBatch.split(Map.of("first", 4, "second", 3)));
    }

    @Test void thePaneWaitCounterAccumulatesIdleWorkersAndExcludesWalking() {
        var stats = new SiteStats();
        String reason = "climbing down to fetch glass_pane";
        stats.worked(10, SiteStats.Use.WALK, reason);
        stats.worked(11, SiteStats.Use.WAIT, reason);
        stats.worked(11, SiteStats.Use.WAIT, reason);
        stats.worked(11, SiteStats.Use.WAIT, reason);
        assertEquals(2, stats.ticks());
        assertEquals(1, stats.spent(SiteStats.Use.WALK));
        assertEquals(reason + " x3", stats.waits(1));
    }
}
