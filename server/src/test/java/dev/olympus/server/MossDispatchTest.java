package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class MossDispatchTest {
    private static final String WALL = "mossy_cobblestone", IRON = "iron_ingot";
    private static final SchematicMaterials.Routes BOOK = SchematicMaterials.routes(VanillaBook.RECIPES,
            SchematicPlan.SOURCES, SchematicPlan.SKILLS);

    @Test void aRejectedMossLoadCanQuoteOneToolButOnlyRealShearsCanStartTheTrip() {
        var bill = Map.of(WALL, 1);
        var pack = Map.of("cobblestone", 2, IRON, 2);
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var supply = new SupplyPlan(bill, bill, bill, stock, 1, BOOK, null);
        var tool = MossRecipes.shears(bill, pack, BOOK);
        assertNotNull(tool);
        Predicate<SupplyPlan.Load> cooled = load -> !load.item().equals("moss_block");
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.CRAFT, "shears", 1, false, tool),
                supply.next(pack, cooled, false, tool));
        assertEquals(2, tool.inputs().stream().filter(IRON::equals).count());
        assertEquals(1, SchematicMaterials.allocate(tool, pack).affordable());
        assertEquals(Map.of("moss_block", 1), supply.gather());
        assertNull(supply.next(pack, cooled, false, null));
        assertNull(supply.next(Map.of(IRON, 1), cooled, false, tool));
        assertNull(supply.next(pack, load -> false, false, tool));
        assertEquals("moss_block", supply.next(pack, load -> true, false, tool).item());
        var brewing = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of("shears", 1), Map.of(), 0, Map.of(), 0);
        assertNull(new SupplyPlan(bill, bill, bill, brewing, 2, BOOK, null).next(pack, cooled, false, tool));
        var equipped = Map.of("cobblestone", 2, "shears", 1);
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "vine", 1, true),
                supply.next(equipped, cooled, true, null));
    }

    @Test void reserveTheFullIronBillBeforeBuyingShears() {
        var one = Map.of(WALL, 1);
        assertNull(MossRecipes.shears(one, Map.of(IRON, 1), BOOK));
        assertNull(MossRecipes.shears(one, Map.of(IRON, 2, "shears", 1), BOOK));
        for (var part : List.of(IRON, "iron_chain", "iron_nugget", "lantern",
                "iron_bars", "iron_door", "iron_trapdoor", "hopper", "unknown_fitting"))
            assertNull(MossRecipes.shears(Map.of(WALL, 1, part, 1), Map.of(IRON, 2), BOOK), part);
        assertNull(MossRecipes.shears(Map.of(WALL, 1, "lantern", 1), Map.of(IRON, 2, "iron_boots", 8), BOOK));
        var lamps = Map.of(WALL, 33, "lantern", 4);
        assertNull(MossRecipes.shears(lamps, Map.of(IRON, 5), BOOK));
        assertNotNull(MossRecipes.shears(lamps, Map.of(IRON, 6), BOOK));
        assertNotNull(MossRecipes.shears(lamps, Map.of(IRON, 5, "iron_nugget", 5), BOOK));
        assertNotNull(MossRecipes.shears(lamps, Map.of(IRON, 2, "lantern", 4), BOOK));
        var mixed = Map.of(WALL, 33, "iron_chain", 1, "lantern", 2, "iron_nugget", 1, IRON, 2);
        // Two ingots due, one for the chain, nineteen nuggets and two for shears.
        assertNull(MossRecipes.shears(mixed, Map.of(IRON, 7), BOOK));
        assertNotNull(MossRecipes.shears(mixed, Map.of(IRON, 8), BOOK));
        var trim = Map.of(WALL, 33, "lantern", 3, "mangrove_slab", 2, "spruce_log", 102, "flowering_azalea", 1);
        assertNull(MossRecipes.shears(trim, Map.of(IRON, 4), BOOK));
        assertNotNull(MossRecipes.shears(trim, Map.of(IRON, 5), BOOK));
    }

    @Test void aMossCooldownAllowsOneSmallErrandForReportedVines() {
        var bill = Map.of("mossy_cobblestone", 33);
        var pack = Map.of("cobblestone", 33, "shears", 1);
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var plan = new SupplyPlan(bill, bill, bill, stock, 16, routes, null);
        var map = new ForageMap();
        var misses = new EmptyTrips();
        for (int i = 0; i < EmptyTrips.ROUND; i++) misses.again("moss_block", 100 * i, EmptyTrips.ROUND);
        int now = 301;
        map.remember("vine", 12, 72, 0, now);
        var direct = MossRecipes.choose(routes.ways("mossy_cobblestone"), pack, true, map, 0, 0, now);
        assertEquals("vine", MossRecipes.plant(direct));
        assertEquals(0, SchematicMaterials.allocate(direct, pack).affordable());

        Predicate<SupplyPlan.Load> open = load -> load.work() == SupplyPlan.Work.GATHER
                && WayWant.passing(load.item()) && misses.wait(load.item(), now) == 0;
        assertEquals(Map.of("moss_block", 33), plan.gather());
        assertEquals("moss_block", plan.next(pack, load -> true).item());
        boolean lead = MossRecipes.vineLead(bill, true, map, 0, 0, now) != null;
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "vine", 4, true), plan.next(pack, open, lead));
        assertEquals("moss_block", plan.next(pack, load -> true, lead).item());
        assertNull(plan.next(pack, load -> false, lead));
        assertNull(plan.next(pack, open));
        assertEquals(Map.of("moss_block", 33), plan.gather());
        assertEquals(List.of(new WayWant("moss_block", SupplyPlan.FEW)),
                WayWant.of(plan.gather(), "spruce_log", item -> true));

        var alternate = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES,
                Set.of("moss_block"), SchematicPlan.SKILLS);
        var retry = new SupplyPlan(bill, bill, bill, stock, 16, alternate, null);
        assertEquals("vine", retry.next(pack, open).item());
    }

    @Test void leadRequiresShearsAndRespectsTheWorkersOriginExpiryAndDirectReservations() {
        var bill = Map.of("mossy_cobblestone", 33);
        var map = new ForageMap();
        map.remember("vine", 100 + MaterialTrip.KNOWN, 70, 2, 40);
        assertNull(MossRecipes.vineLead(bill, true, map, 99, 2, 40));
        assertNull(MossRecipes.vineLead(bill, false, map, 100, 2, 40));
        for (var plant : List.of("vine", "moss_block"))
            assertNull(MossRecipes.vineLead(Map.of("mossy_cobblestone", 33, plant, 1), true, map, 100, 2, 40));
        var report = MossRecipes.vineLead(bill, true, map, 100, 2, 40);
        assertNotNull(report);
        map.checked("vine", report, 40);
        assertNull(MossRecipes.vineLead(bill, true, map, 100, 2, 41));
        assertEquals(report, MossRecipes.vineLead(bill, true, map, 100, 2, 36_040));
        assertNull(MossRecipes.vineLead(bill, true, map, 100, 2, 36_041));
    }

    @Test void countOnlyUncoveredCraftsAndRespectOtherTripsAndClosedRoutes() {
        var pack = Map.of("cobblestone", 33, "shears", 1, "moss_block", 3, "vine", 5);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        assertEquals(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "vine", 2, true),
                fallback(routes, pack, Map.of("moss_block", 23), Map.of()));
        assertNull(fallback(routes, pack, Map.of("moss_block", 25), Map.of()));
        assertNull(fallback(routes, pack, Map.of("vine", 2), Map.of()));
        assertNull(fallback(routes, pack, Map.of(), Map.of("vine", 1)));
        assertNull(fallback(routes, pack, Map.of(), Map.of("moss_block", 1)));
        var shut = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, Set.of("vine"), SchematicPlan.SKILLS);
        assertNull(fallback(shut, pack, Map.of(), Map.of()));
        var mossOnly = routes.ways("mossy_cobblestone").stream().filter(r -> "moss_block".equals(MossRecipes.plant(r))).toList();
        assertNull(fallback(SchematicMaterials.routes(mossOnly, SchematicPlan.SOURCES, SchematicPlan.SKILLS),
                pack, Map.of(), Map.of()));
    }

    private static SupplyPlan.Load fallback(SchematicMaterials.Routes routes, Map<String, Integer> pack,
                                            Map<String, Integer> coming, Map<String, Integer> out) {
        var bill = Map.of("mossy_cobblestone", 33);
        var stock = new SupplyPlan.Stock(pack, pack, Map.of(), coming, Map.of(), 0, out, 0);
        var plan = new SupplyPlan(bill, bill, bill, stock, 16, routes, null);
        return plan.next(pack, load -> load.work() == SupplyPlan.Work.GATHER && load.item().equals("vine"), true);
    }
}
