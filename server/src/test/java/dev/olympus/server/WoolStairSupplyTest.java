package dev.olympus.server;

import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WoolStairSupplyTest {
    private static final String STAIRS = "white_wool_stairs", WOOL = "white_wool";
    private static final Map<String, Integer> BILL = Map.of(STAIRS, 2);

    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void thePinnedTableRecipeRequiresOneWorkerToHoldTheWholeBatch() {
        var recipe = SchematicMaterials.recipe(STAIRS, Map.of(WOOL, 1), SchematicPlan.executable(VanillaBook.RECIPES),
                SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        assertEquals("minecraft:white_wool_stairs", recipe.id());
        assertTrue(recipe.table());
        assertEquals(4, recipe.count());
        assertEquals(6, recipe.slots().stream().filter(slot -> slot.equals(List.of(WOOL))).count());
        for (int carried : List.of(1, 2, 4, 5))
            assertEquals(0, SchematicMaterials.allocate(recipe, Map.of(WOOL, carried)).affordable());
        var together = SchematicMaterials.allocate(recipe, Map.of(WOOL, 6));
        assertEquals(1, SchematicMaterials.batches(recipe, together, BILL.get(STAIRS)));
    }

    @Test void theSouthFacingPairCanBePlacedFromTheOpenNorthSideBeforeTheSlabs() {
        var bench = new ClickBench();
        var want = ClickBench.state(STAIRS + "[facing=south,half=bottom,shape=straight,waterlogged=false]");
        var stack = new ItemStack(want.getBlock().asItem());
        assertEquals(STAIRS, StudioHarvest.id(want));
        assertEquals(Direction.SOUTH.ordinal(), ClickSpots.look(want));
        assertFalse(Trim.late(STAIRS));
        for (var cell : List.of(ClickBench.CELL, ClickBench.CELL.east())) {
            bench.set(cell.below(), ClickBench.state("oak_planks"));
            bench.set(cell.north().below(), ClickBench.state("oak_planks"));
            bench.set(cell.south(), ClickBench.state("cobbled_deepslate_stairs[facing=south,half=top]"));
            bench.set(cell.above(), ClickBench.state("cobbled_deepslate_stairs[facing=south,half=top]"));
            var found = new ArrayList<ClickBench.Shot>();
            bench.shots(stack, cell, want, shot -> shot.feet().equals(cell.north()) && shot.state() == want && found.add(shot));
            assertFalse(found.isEmpty());
            bench.set(cell, found.getFirst().state());
        }
    }

    @Test void aQuietSiteNeedsTheTwoIdleWoolCarriersEvenWhenItNeedsNoMoreBuilders() {
        // Model the split after recovery. Only the one-wool pack is already on the crew.
        var site = new CrewBalance.Site(37 * 29, 25, BILL, BILL, Map.of(WOOL, 1),
                Map.of(CrewBalance.State.WORKING, 5, CrewBalance.State.IDLE, 10), true);
        var four = new CrewBalance.Free<>("four", Map.of(WOOL, 4), new int[]{8});
        var two = new CrewBalance.Free<>("two", Map.of(WOOL, 2), new int[]{180});
        assertEquals(0, site.room());
        assertTrue(CrewBalance.offers(List.of(site), List.of(four, two), who -> false).isEmpty());
        assertEquals(List.of(new CrewBalance.Offer<>("four", 0), new CrewBalance.Offer<>("two", 0)),
                CrewBalance.offers(List.of(site), List.of(four, two), who -> true));
    }

    @Test void onlySpareWhiteWoolFundsWholeBatchesAfterCarriedStairs() {
        var bill = Map.of(STAIRS, 5, WOOL, 2);
        assertEquals(12, CrewStock.inputs(bill, Map.of(WOOL, 2)).wool());
        var shortOne = CrewStock.inputs(bill, Map.of(STAIRS, 1, WOOL, 7));
        assertEquals(1, shortOne.wool());
        assertEquals(1, shortOne.brings(Map.of(WOOL, 64), 0));
        assertFalse(CrewStock.inputs(bill, Map.of(STAIRS, 1, WOOL, 8)).missing());
        assertFalse(CrewStock.inputs(bill, Map.of(STAIRS, 5)).missing());
        // The first two in a free pack already count toward open wool cells.
        var empty = CrewStock.inputs(bill, Map.of());
        assertEquals(1, empty.brings(Map.of(WOOL, 3), 2));
        assertEquals(0, empty.brings(Map.of("gray_wool", 6, "string", 24), 0));
    }

    private static CrewBalance.Site quiet(Map<String, Integer> bill, Map<String, Integer> held, int capacity) {
        return new CrewBalance.Site(37 * 29, capacity, bill, bill, held, Map.of(CrewBalance.State.WORKING, 3), true);
    }

    @Test void idleOffersStopAtSixAndRespectTheRouteAndCrewLimit() {
        var sites = List.of(quiet(BILL, Map.of(WOOL, 5), 25), quiet(BILL, Map.of(WOOL, 6), 25),
                quiet(BILL, Map.of(WOOL, 5), 3), quiet(BILL, BILL, 25));
        var idle = new CrewBalance.Free<>("idle", Map.of(WOOL, 2), new int[]{8, 8, 8, 8});
        var blocked = new CrewBalance.Free<>("blocked", Map.of(WOOL, 6), new int[]{-1, -1, -1, -1});
        var busy = new CrewBalance.Free<>("busy", Map.of(WOOL, 6), new int[]{1, 1, 1, 1});
        assertEquals(List.of(new CrewBalance.Offer<>("idle", 0)),
                CrewBalance.offers(sites, List.of(idle, blocked, busy), who -> !who.equals("busy")));
    }

    @Test void aDirectWoolRequestCannotTakeAnotherSitesLastStairBatch() {
        var other = quiet(Map.of(WOOL, 1), Map.of(), 25);
        var donor = new CrewBalance.Helper<>("carrier", 0, CrewBalance.State.IDLE, false, Map.of(WOOL, 2));
        var bill = Map.of(STAIRS, 2, WOOL, 1);
        var needed = quiet(bill, Map.of(WOOL, 8), 25);
        var spare = quiet(bill, Map.of(WOOL, 9), 25);
        assertTrue(CrewBalance.calls(List.of(needed, other), List.of(donor), List.of()).isEmpty());
        assertEquals(List.of("carrier"), CrewBalance.calls(List.of(spare, other), List.of(donor), List.of()));
        var finished = quiet(BILL, Map.of(STAIRS, 2, WOOL, 2), 25);
        assertEquals(List.of("carrier"), CrewBalance.calls(List.of(finished, other), List.of(donor), List.of()));
        var both = new CrewBalance.Helper<>("both", 0, CrewBalance.State.IDLE, false, finished.held());
        assertTrue(CrewBalance.calls(List.of(finished, other), List.of(both), List.of()).isEmpty());
    }
}
