package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Parts;
import dev.olympus.server.SupplyPlan.Stock;
import dev.olympus.server.SupplyPlan.Work;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** Pieces out of several raw goods, which come home in as many packs. With the recipes of the game. */
class MixedPiecesTest {
    private static SchematicMaterials.Routes routes;

    @BeforeAll static void book() {
        ClickBench.start();
        routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
    }

    private static SupplyPlan plan(Map<String, Integer> bill, Map<String, Integer> here) {
        return new SupplyPlan(bill, bill, bill, new Stock(here, here, Map.of(), Map.of(), Map.of(), 0, Map.of(), 0), 10, routes, null);
    }

    @Test void oneKindAfterTheOther() {
        var plan = plan(Map.of("coarse_dirt", 16), Map.of("gravel", 8, "dirt", 11));
        assertEquals(List.of("coarse_dirt"), plan.benched());
        assertEquals(new Parts("dirt", 8, 16), plan.parts("coarse_dirt", 16, Map.of(), false));
        assertEquals(new Parts("dirt", 5, 16), plan.parts("coarse_dirt", 16, Map.of("gravel", 8, "dirt", 3), false));
        assertEquals(new Parts("gravel", 8, 16), plan.parts("coarse_dirt", 16, Map.of("dirt", 8), false));
        assertEquals(new Parts("", 0, 16), plan.parts("coarse_dirt", 16, Map.of("dirt", 8, "gravel", 8), false));
        assertEquals(new Load(Work.CRAFT, "coarse_dirt", 16), plan.step("coarse_dirt", 16, Map.of("dirt", 8, "gravel", 8)));
        assertEquals(new Parts("dirt", 2, 4), plan(Map.of("coarse_dirt", 16), Map.of("gravel", 3, "dirt", 8)).parts("coarse_dirt", 16, Map.of(), false), "one turn is better than none");
        assertNull(plan(Map.of("coarse_dirt", 16), Map.of("gravel", 8)).parts("coarse_dirt", 16, Map.of(), false), "nobody has any earth");
    }

    /** Whoever has the most of it gets the rest, for all pieces at once. */
    @Test void asFewGiftsAsPossible() {
        var plan = plan(Map.of("coarse_dirt", 31), Map.of("gravel", 20, "dirt", 20));
        var goods = plan.goods("coarse_dirt", 31, false);
        assertEquals(new SupplyPlan.Goods(Map.of("gravel", 16, "dirt", 16), 31), goods);
        assertEquals(16, goods.in(Map.of("gravel", 20)));
        assertEquals(3, goods.in(Map.of("dirt", 3, "wheat", 9)));
        assertEquals(new Parts("dirt", 16, 31), goods.lacks(Map.of("gravel", 20)));
        assertEquals(15, plan(Map.of("coarse_dirt", 31), Map.of("gravel", 9, "dirt", 20)).goods("coarse_dirt", 31, true).pieces());
        assertNull(plan(Map.of("coarse_dirt", 31), Map.of("gravel", 5, "dirt", 20)).goods("coarse_dirt", 31, true), "nobody walks for a third of it before the wall waits");
        assertEquals(7, plan(Map.of("coarse_dirt", 31), Map.of("gravel", 5, "dirt", 20)).goods("coarse_dirt", 31, false).pieces());
        assertNull(plan.goods("oak_door", 3, false), "one kind has its own order");
    }

    @Test void whatIsMixedForOthersCountsAsWell() {
        var plan = plan(Map.of("mud_bricks", 16, "mud_brick_stairs", 8), Map.of("mud", 30, "wheat", 30));
        assertTrue(plan.benched().contains("packed_mud"));
        assertTrue(plan.open("packed_mud"));
        assertEquals(24, plan.missing("packed_mud"));
        assertEquals(new Parts("mud", 24, 24), plan.parts("packed_mud", 24, Map.of("wheat", 30), false));
    }

    @Test void whatHasToBurnHasBurntAlready() {
        var panes = Map.of("red_stained_glass", 8);
        assertNull(plan(panes, Map.of("sand", 8, "red_dye", 1)).parts("red_stained_glass", 8, Map.of(), false));
        assertEquals(new Parts("glass", 8, 8), plan(panes, Map.of("glass", 8, "red_dye", 1)).parts("red_stained_glass", 8, Map.of(), false));
        assertNull(plan(Map.of("red_stained_glass", 8, "glass", 6), Map.of("glass", 8, "red_dye", 1)).parts("red_stained_glass", 8, Map.of(), false), "the clear ones are laid as they are");
    }

    /** All wood is one, so a fence with sticks out of another kind stays with the boards. */
    @Test void aFenceIsNotMixed() {
        var bill = Map.of("spruce_fence", 3);
        var plan = new SupplyPlan(bill, bill, bill, new Stock(Map.of("spruce_planks", 9), Map.of("spruce_planks", 9), Map.of(), Map.of(), Map.of(), 0, Map.of(), 0), 10, routes, "oak_log");
        assertEquals(List.of("spruce_fence"), plan.benched());
        assertEquals(new Parts("spruce_planks", 6, 3), plan.parts("spruce_fence", 3, Map.of(), false));
    }

    /** Everything the default house takes can be made when each raw material lies in a pack of its own. Before this it was not: lanterns, mud bricks, coarse dirt, carpets, beds and books. */
    @Test void everyKindOfTheDefaultHouse() throws IOException {
        var bill = new HashMap<String, Integer>();
        RareKindTest.plan("default").bill.forEach((item, count) -> bill.put(item, Math.min(count, 8)));
        bill.keySet().removeAll(List.of("dirt", "grass_block"));
        bill.keySet().removeAll(SchematicMaterials.plan(bill, Map.of(), routes).missing().keySet());
        var packs = new ArrayList<Map<String, Integer>>();
        SchematicMaterials.plan(bill, Map.of(), routes).gather().forEach((raw, count) -> packs.add(new HashMap<>(Map.of(raw, 2 * count + 8))));
        for (int turn = 0; turn < 400 && turn(bill, packs); turn++) {}
        var end = all(packs);
        var left = new TreeSet<String>();
        // The bark comes off at the wall.
        bill.forEach((item, count) -> { if (end.getOrDefault(item, 0) < count && !item.startsWith("stripped_")) left.add(item); });
        assertEquals(new TreeSet<String>(), left);
    }

    private static Map<String, Integer> all(List<Map<String, Integer>> packs) {
        var all = new HashMap<String, Integer>();
        for (var pack : packs) pack.forEach((item, count) -> all.merge(item, count, Integer::sum));
        return all;
    }

    /** Somebody makes what its pack pays for, or a mate hands over what it lacks. */
    private static boolean turn(Map<String, Integer> bill, List<Map<String, Integer>> packs) {
        var plan = plan(bill, all(packs));
        for (var held : packs) if (plan.next(held, load -> load.work() != Work.GATHER) instanceof Load load && make(held, load)) return true;
        for (var item : plan.benched()) for (var held : packs) {
            if (plan.missing(item) < 1 || !(plan.parts(item, plan.missing(item), held, false) instanceof Parts parts)) continue;
            if (parts.count() > 0) {
                int left = parts.count();
                for (var mate : packs) if (mate != held) {
                    int gives = Math.min(left, mate.getOrDefault(parts.item(), 0));
                    if (gives == 0) continue;
                    take(mate, parts.item(), gives);
                    held.merge(parts.item(), gives, Integer::sum);
                    left -= gives;
                }
                return true;
            }
            if (plan.step(item, parts.pieces(), held) instanceof Load step && make(held, step)) return true;
        }
        return false;
    }

    private static boolean make(Map<String, Integer> held, Load load) {
        for (var recipe : routes.ways(load.item())) {
            var run = SchematicMaterials.allocate(recipe, held);
            if (run.affordable() < 1 || (recipe.kind() == Kind.SMELT) != (load.work() == Work.SMELT)) continue;
            int runs = Math.min(run.affordable(), Math.max(1, Math.ceilDiv(load.count(), recipe.count())));
            for (var input : run.inputs()) if (!input.isEmpty()) take(held, input, runs);
            held.merge(load.item(), runs * recipe.count(), Integer::sum);
            return true;
        }
        return false;
    }

    private static void take(Map<String, Integer> held, String item, int count) {
        if (held.merge(item, -count, Integer::sum) <= 0) held.remove(item);
    }
}
