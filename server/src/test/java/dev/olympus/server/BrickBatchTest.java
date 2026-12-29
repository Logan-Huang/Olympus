package dev.olympus.server;

import dev.olympus.server.SchematicBuild.BrickBatch;
import dev.olympus.server.SupplyPlan.Load;
import dev.olympus.server.SupplyPlan.Work;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BrickBatchTest {
    private static final Map<String, Integer> WALL = Map.of("brick_wall", 1);
    private static final Map<String, Integer> EMPTY = Map.of();

    private static SupplyPlan plan(Map<String, Integer> held) {
        var stock = new SupplyPlan.Stock(held, held, EMPTY, EMPTY, EMPTY, 0, EMPTY, 0);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        return new SupplyPlan(EMPTY, WALL, WALL, stock, 4, routes, null);
    }

    @Test void splitFiredStockCoversTheDigAndEachWorkerFormsItsOwnBlocks() {
        var loose = Map.of("brick", 24);
        var supply = plan(loose);
        assertFalse(supply.owed("clay_ball"));
        // Four go together without a bench. One handoff then brings the six blocks to it, see gridUsesOnlyTheUnformedBalance.
        assertEquals(new Load(Work.CRAFT, "bricks", 2), supply.next(Map.of("brick", 8), load -> true));
        assertEquals(new Load(Work.CRAFT, "bricks", 4), supply.next(Map.of("brick", 16), load -> true));
        assertEquals(new Load(Work.CRAFT, "bricks", 6), supply.next(loose, load -> true));
        var blocks = Map.of("bricks", 6);
        assertEquals(new Load(Work.CRAFT, "brick_wall", 6), plan(blocks).next(blocks, load -> true));
    }

    @Test void noLoadTurnMayYieldItsOwnUnfundedSelectionButNeverAnotherWorkersClaim() {
        var due = Map.of("spruce_log", 98, "spruce_stairs", 52, "spruce_fence", 17, "spruce_trapdoor", 14,
                "spruce_slab", 3, "spruce_planks", 1, "spruce_door", 1, "brick_wall", 1);
        var here = Map.of("brick", 24, "glass_pane", 12);
        var all = Map.of("brick", 24, "glass_pane", 12, "clay_ball", 16, "coal", 8);
        var stock = new SupplyPlan.Stock(here, all, EMPTY, EMPTY, EMPTY, 0, Map.of("spruce_log", 2), 0);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        var packs = Map.of("donor", Map.of("brick", 8, "glass_pane", 12), "owner", Map.of("brick", 16));
        for (var next : java.util.List.of(EMPTY, Map.of("spruce_log", 64), WALL)) {
            var supply = new SupplyPlan(next, due, due, stock, 4, routes, "spruce_log");
            // The old idle-only filter removed the requester every time it picked an unpaid cell.
            assertNull(BrickBatch.split(Map.of("donor", packs.get("donor")), due, supply));
            assertEquals(new BrickBatch<>("owner", "donor", "brick", 8),
                    BrickBatch.request("owner", packs, "owner"::equals, due, supply));
            assertNull(BrickBatch.request("owner", packs, "donor"::equals, due, supply));
            assertNull(BrickBatch.request("owner", packs, who -> true, due, supply));
            assertNull(BrickBatch.request("donor", packs, who -> false, due, supply));
            assertEquals(new Load(Work.CRAFT, "bricks", 6),
                    supply.next(Map.of("brick", 24), load -> load.work() == Work.CRAFT));
        }
    }

    @Test void moveOnlyEightToTheLargerHolderOnce() {
        var packs = new LinkedHashMap<String, Map<String, Integer>>();
        packs.put("first", Map.of("brick", 8, "coal", 8));
        packs.put("second", Map.of("brick", 16, "glass_pane", 12));
        var supply = plan(Map.of("brick", 24));
        assertEquals(new BrickBatch<>("second", "first", "brick", 8), BrickBatch.split(packs, WALL, supply));
        packs.put("first", Map.of("brick", 12));
        assertEquals(new BrickBatch<>("second", "first", "brick", 8), BrickBatch.split(packs, WALL, supply));
        packs.put("first", Map.of("brick", 4));
        packs.put("second", Map.of("brick", 24));
        assertNull(BrickBatch.split(packs, WALL, supply));
        packs.put("second", Map.of("brick", 16));
        assertNull(BrickBatch.split(packs, WALL, supply));
    }

    @Test void gridUsesOnlyTheUnformedBalanceThenBlocksCanMoveToTheBench() {
        var packs = new LinkedHashMap<String, Map<String, Integer>>();
        packs.put("first", Map.of("brick", 8, "bricks", 2));
        packs.put("second", Map.of("brick", 8));
        assertEquals(new BrickBatch<>("first", "second", "brick", 8),
                BrickBatch.split(packs, WALL, plan(Map.of("brick", 16, "bricks", 2))));
        packs.put("first", Map.of("bricks", 2));
        packs.put("second", Map.of("bricks", 4));
        var supply = plan(Map.of("bricks", 6));
        assertEquals(new BrickBatch<>("second", "first", "bricks", 2), BrickBatch.split(packs, WALL, supply));
        packs.put("first", EMPTY);
        packs.put("second", Map.of("bricks", 6));
        assertNull(BrickBatch.split(packs, WALL, supply));
    }

    @Test void noGiftForDirectlyOwedStockAnAlreadyFundedWallOrAOneBlockQuote() {
        var packs = Map.of("a", Map.of("brick", 8), "b", Map.of("brick", 16));
        var supply = plan(Map.of("brick", 24));
        assertNull(BrickBatch.split(packs, EMPTY, supply));
        assertNull(BrickBatch.split(packs, Map.of("brick_wall", 1, "bricks", 1), supply));
        assertNull(BrickBatch.split(packs, Map.of("brick_wall", 1, "flower_pot", 1), supply));
        assertNull(BrickBatch.split(packs, WALL, plan(Map.of("brick", 24, "brick_wall", 1))));

        var stock = new SupplyPlan.Stock(Map.of("brick", 24), Map.of("brick", 24), EMPTY, EMPTY, EMPTY, 0, EMPTY, 0);
        var routes = SchematicMaterials.routes(VanillaBook.RECIPES, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        assertNull(BrickBatch.split(packs, WALL, new SupplyPlan(EMPTY, WALL, WALL, stock, 4, routes, null, true)));
    }
}
