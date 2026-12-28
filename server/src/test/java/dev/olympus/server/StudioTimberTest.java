package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class StudioTimberTest {
    @Test void exactPostsCannotBeMilledOrSubstitutedByLargerStacks() {
        var cost = Map.of("birch_log", 3, "birch_planks", 4, "spruce_slab", 6, "spruce_stairs", 4);
        var inventory = List.of(new Stack("oak_log", 64), new Stack("birch_log", 4), new Stack("oak_slab", 64),
                new Stack("spruce_log", 1), new Stack("spruce_planks", 1), new Stack("reserved:minecraft:spruce_log", 64));
        var first = StudioTimber.reserve(cost, inventory, false, "birch");
        assertEquals(1, first.logs());
        assertEquals("spruce", first.exact().missing());
        assertEquals("1 spruce log", first.exact().shortage());
        assertEquals(1, first.exact().needs().get("spruce_log"));
        assertEquals(4, first.exact().needs().get("spruce_planks"));
        var need = new StockRun.Need(0, 0, first.exact().needs());
        assertNull(need.match(Map.of("birch_log", 48, "oak_planks", 64)));
        assertEquals(new HomeChest.Gift("spruce_log", 1), need.match(Map.of("oak_log", 32, "spruce_log", 10)));
        assertFalse(StudioTimber.accepts("birch_log", "spruce"));
        assertTrue(StudioTimber.accepts("spruce_planks", "spruce"));
        var birch = first.exact().milling().getFirst();
        assertEquals("birch_planks", birch.output());
        assertEquals(new Stack("birch_log", 1), birch.inputs(inventory).get(1));
        assertEquals(Stack.EMPTY, birch.inputs(inventory).get(0));
        var stocked = List.of(new Stack("spruce_stairs", 4), new Stack("spruce_slab", 6), new Stack("birch_log", 4));
        var paid = StudioTimber.reserve(cost, stocked, false, "birch");
        assertEquals(0, paid.logs());
        assertEquals(1, paid.batches());
        assertTrue(paid.exact().cuts().isEmpty());
    }

    @Test void doorFencesAndToolsReserveSpecificWoodBeforeAnyClick() {
        var cost = Map.of("dark_oak_door", 1, "spruce_fence", 3);
        var bag = List.of(new Stack("oak_door", 1), new Stack("oak_fence", 3), new Stack("oak_planks", 64),
                new Stack("dark_oak_planks", 12), new Stack("spruce_planks", 4));
        var quote = StudioTimber.reserve(cost, bag, true, "dark_oak");
        assertTrue(quote.door());
        assertEquals(0, quote.logs());
        assertEquals(1, quote.fences());
        assertEquals(1, quote.sticks());
        var exact = quote.exact();
        for (String recipe : List.of("sticks", "crafting_table", "door")) {
            var batch = exact.assembly(recipe, 1);
            var inputs = batch.inputs(bag);
            assertEquals(bag.get(3), inputs.get(3));
            assertEquals(Stack.EMPTY, inputs.get(2));
            assertEquals(Stack.EMPTY, inputs.get(4));
            assertEquals(batch.output(), CraftPlan.prepare(recipe, 1, 3, inputs).orElseThrow().getFirst().output());
        }
        assertEquals("spruce_fence", exact.cuts().getFirst().output());
        assertEquals("bamboo_block", StudioTimber.log("bamboo"));
        assertEquals("warped_stem", StudioTimber.log("warped"));
        assertEquals("1 warped stem", StudioTimber.describe("warped", 1));
        assertEquals("3 dark oak logs", StudioTimber.describe("dark_oak", 3));
        assertEquals("3 bamboo blocks", StudioTimber.describe("bamboo", 3));
        assertEquals(3, StudioTimber.reserve(Map.of("bamboo_planks", 5), List.of(), false, "bamboo").logs());
    }

    @Test void eachAssignedBidMatchesTheSingleSpeciesOrMixedPreview() {
        for (String style : StudioHouses.STYLES) for (int width : List.of(7, 11, 15)) {
            var mixed = Blueprint.house(style, width, width == 15 ? 9 : 7, "birch", 1);
            var local = StudioHouses.local(mixed, "birch");
            boolean accent = false;
            for (var plan : List.of(mixed, local)) {
                var layout = new BuildLayout(StudioHouses.timber(plan), false, true);
                assertTrue(layout.revised(layout.plan()).lockedWood());
                for (int i = 0; i < 3; i++) {
                    var kit = layout.reserve(layout.cost(i), List.of(new Stack("oak_log", 64)), i == 0);
                    assertNotNull(kit.exact());
                    assertFalse(kit.exact().needs().containsKey("oak_log"));
                    if (plan == local) assertFalse(kit.exact().needs().containsKey("spruce_log"));
                    else accent |= kit.exact().needs().containsKey("spruce_log");
                }
            }
            assertTrue(accent, style + width);
        }
    }

    @Test void rotatedLegacyGalleryCreditsItsOldMixedReceiptsAndPricesOnlyUnbuiltWood() {
        var old = StudioHouses.patterns(11).get(StudioHouses.STYLES.size());
        var layout = new BuildLayout(Blueprint.receipt(11, 7, old).rotate(1), false, true);
        var paid = new java.util.HashSet<Blueprint.Block>(layout.lower(5, java.util.Set.of(5)));
        for (int side : List.of(1, 2))
            layout.columns(side).stream().flatMap(x -> layout.lower(x, java.util.Set.of(x)).stream())
                    .limit(side == 1 ? 15 : 25).forEach(paid::add);
        assertEquals(44, paid.size());
        var colors = new java.util.HashMap<Blueprint.Block, String>();
        for (var b : layout.local().blocks()) {
            if (paid.contains(b) && b.item().endsWith("_planks")) colors.put(b, "birch_planks");
            else if (b.item().startsWith("birch_")) colors.put(b, b.item().replace("birch_", "oak_"));
        }
        var plan = layout.stonework(colors);
        var positions = paid.stream().map(b -> layout.world(b)).map(b -> List.of(b.x(), b.y(), b.z())).toList();
        var verified = java.util.stream.IntStream.range(0, plan.blocks().size()).filter(i -> {
            var b = plan.blocks().get(i);
            return positions.contains(List.of(b.x(), b.y(), b.z()));
        }).boxed().toList();
        var entry = new ProjectJournal.Entry(1, "Hearth house", "halted", 0, 64, 0, 7, 11,
                List.of("Atlas", "Athena", "Hermes"), plan.blocks(), verified);
        var restored = GalleryEntrance.paid(entry);
        assertNotNull(restored);
        assertEquals(44, restored.receipts().size());
        var priced = new BuildLayout(StudioHouses.timber(restored.layout().plan()), false, true);
        var frame = new GalleryFrame(priced, restored.receipts());
        for (int side : List.of(1, 2)) {
            var cost = new java.util.HashMap<>(priced.cost(side));
            frame.credit(side, cost);
            var oak = new Stack("oak_log", 64);
            var shortage = priced.reserve(cost, List.of(oak), false);
            assertEquals("spruce", shortage.exact().missing());
            assertFalse(shortage.exact().needs().containsKey("birch_log"));
            var spruce = new Stack("spruce_log", shortage.logs());
            assertEquals(0, priced.reserve(cost, List.of(oak, spruce), false).logs());
        }
    }

    /** Nobody climbs down for stairs while the others are out for the logs that they are made of. */
    @org.junit.jupiter.api.Test void boardsAndWhatIsCutOutOfThemBeginWithALog() {
        for (var item : List.of("oak_planks", "oak_stairs", "oak_slab", "oak_door", "oak_fence_gate")) assertEquals("oak_log", StudioTimber.source(item), item);
        assertEquals("dark_oak_log", StudioTimber.source("dark_oak_stairs"));
        assertEquals("crimson_stem", StudioTimber.source("crimson_planks"));
        for (var item : List.of("stone_brick_stairs", "stone_bricks", "glass", "dirt", "oak_log", "furnace")) assertNull(StudioTimber.source(item), item);
    }
}
