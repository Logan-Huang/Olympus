package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StudioMasonryTest {
    private static Blueprint.Block cell(int x, int y, int z, String id) {
        return new Blueprint.Block(x, y, z, id, y == 0 ? Blueprint.Role.WALL : Blueprint.Role.ROOF);
    }

    @Test void purchasesRealWholeBatchesAndPreservesRawStoneRequiredInWalls() {
        var block = cell(0, 0, 0, "birch_planks");
        var stair = cell(0, 3, 0, "spruce_stairs");
        var slab = cell(0, 4, 0, "spruce_slab");
        var preference = Map.of(block, "stone", stair, "stone_brick_stairs", slab, "stone_brick_slab");
        var stock = List.of(new Stack("stone", 13));
        var bid = StudioMasonry.quote(preference, stock, true);
        assertEquals(preference, bid.cells());
        assertEquals(Map.of("stone_bricks", 3), bid.crafts());
        assertTrue(CraftPlan.prepare("stone_bricks", 3, 2, stock).isPresent());
        var bag = List.of(new Stack("stone", 1), new Stack("stone_bricks", 12));
        var cost = Map.of("stone", 1, "stone_brick_stairs", 1, "stone_brick_slab", 1);
        assertTrue(GalleryRoof.supplied(cost, bag));
        assertEquals(9, GalleryRoof.debit(cost, bag, "stone_bricks"));
        assertFalse(GalleryRoof.supplied(cost, List.of(new Stack("stone", 1), new Stack("stone_bricks", 8))));
        assertTrue(StudioMasonry.quote(preference, bag, true).crafts().isEmpty());
        var partial = StudioMasonry.quote(preference, List.of(new Stack("stone", 12)), true);
        assertEquals(2, partial.crafts().get("stone_bricks"));
        assertTrue(partial.cells().containsKey(block));
        assertFalse(partial.cells().containsKey(slab));
        assertTrue(StudioMasonry.quote(preference, stock, false).crafts().isEmpty());
    }

    @Test void exactCustomPaletteKeepsItsShapeAndSelectsRealSandstoneInTheProbe() {
        var palette = new StudioPalette();
        assertEquals("sandstone", palette.select(22, 0).panel());
        for (var finish : List.of(new Protocol.Finish("sandstone", "cobbled_deepslate"),
                new Protocol.Finish("calcite", "deepslate_tiles"), new Protocol.Finish("cyan_wool", "sandstone"))) {
            var plan = StudioHouses.finish(Blueprint.cottage("tide", 11, 7, "oak", 1), finish);
            var timber = new BuildLayout(StudioHouses.timber(plan), false);
            var intent = StudioMasonry.assigned(plan, timber);
            assertTrue(intent.containsValue(finish.panel()));
            assertTrue(intent.containsValue(StudioPalette.cut(finish.tile()) + "_stairs"));
            var bag = intent.values().stream().distinct().map(id -> new Stack(id, 64)).toList();
            var bid = StudioMasonry.quote(intent, bag, true);
            assertEquals(intent, bid.cells());
            assertTrue(bid.crafts().isEmpty());
            assertTrue(bid.needs().isEmpty());
            var receipt = timber.stonework(bid.cells());
            assertEquals(plan.blocks().size(), receipt.blocks().size());
            for (var e : intent.entrySet()) {
                assertTrue(TransferPlan.allowed(e.getValue()));
                assertFalse(TransferPlan.allowed("reserved:minecraft:" + e.getValue()));
                assertTrue(receipt.blocks().contains(timber.world(new Blueprint.Block(e.getKey().x(), e.getKey().y(),
                        e.getKey().z(), e.getValue(), e.getKey().role()))));
            }
        }
    }

    @Test void unavailableCoursesStayOutstandingEvenWithAlternativeStock() {
        var left = cell(0, 0, 0, "oak_planks");
        var right = cell(1, 0, 0, "oak_planks");
        var stair = cell(1, 4, 1, "oak_stairs");
        var bill = Map.of(left, "cobblestone", right, "cobblestone", stair, "stone_brick_stairs");
        var stock = List.of(new Stack("cobblestone", 1), new Stack("cobbled_deepslate", 2),
                new Stack("stone_brick_stairs", 1));
        var bid = StudioMasonry.quote(bill, stock, true);
        assertEquals(Map.of(stair, "stone_brick_stairs"), bid.cells());
        assertEquals(1, bid.quarry());
        assertEquals(Map.of("cobblestone",1), bid.needs());
        var poor = StudioMasonry.quote(bill, List.of(new Stack("cobblestone", 6)), true);
        assertEquals(Map.of(left, "cobblestone", right, "cobblestone"), poor.cells());
        assertEquals(0, poor.quarry());
        assertEquals(6, poor.needs().get("stone_bricks"));
        assertEquals(8, poor.needs().get("stone"));
        var slate = StudioMasonry.quote(bill, List.of(new Stack("cobbled_deepslate", 8)), true);
        assertTrue(slate.cells().isEmpty());
        assertFalse(slate.needs().containsKey("cobbled_deepslate"));
        assertFalse(StudioMasonry.compatible("cobblestone", "oak_slab"));
        assertFalse(StudioMasonry.compatible("cobblestone_stairs", "stone_brick_slab"));
        assertFalse(StudioMasonry.compatible("cobblestone", "tnt"));
    }

    @Test void studioWindowsUseTheirSpecifiedPanesAndCanCraftFromGlass() {
        var plan = Blueprint.cottage("tide", 11, 7, "birch", 3);
        var layout = new BuildLayout(StudioHouses.timber(plan), false, true);
        var panes = StudioMasonry.assigned(plan, layout).entrySet().stream()
                .filter(e -> e.getValue().equals("glass_pane"))
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        assertFalse(panes.isEmpty());
        assertTrue(panes.keySet().stream().allMatch(b -> b.item().equals("birch_fence")));
        var stone = StudioMasonry.quote(panes, List.of(new Stack("cobblestone", 64)), true);
        assertTrue(stone.cells().isEmpty());
        assertEquals(0, stone.quarry());
        assertEquals(Map.of("glass_pane", panes.size(), "glass", 6 * Math.ceilDiv(panes.size(), 16)), stone.needs());
        var cut = StudioMasonry.quote(panes, List.of(new Stack("glass", 6 * Math.ceilDiv(panes.size(), 16))), true);
        assertEquals(Map.of("glass_pane", Math.ceilDiv(panes.size(), 16)), cut.crafts());
        assertEquals(panes, cut.cells());
        var shortGlass = StudioMasonry.quote(panes, List.of(new Stack("glass", 5), new Stack("birch_fence", 64)), true);
        assertTrue(shortGlass.cells().isEmpty());
        assertEquals(panes, StudioMasonry.quote(panes, List.of(new Stack("glass_pane", panes.size())), true).cells());
        var placed = plan.blocks().stream().filter(b -> b.item().equals("glass_pane")).findFirst().orElseThrow();
        var paid = java.util.Set.of(placed);
        var restored = new BuildLayout(StudioHouses.timber(plan, paid), false, true);
        assertEquals(1, restored.plan().materials().get("glass_pane"));
        var frame = new GalleryFrame(restored, paid);
        assertEquals(1, restored.local().blocks().stream().filter(frame::paid).count());
    }

    @Test void automaticLocalEditionDecidesBeforeWorkAndManualPalettesAreUnchanged() {
        for (String style : StudioHouses.STYLES) for (int width : List.of(7, 11, 15)) {
            var plan = Blueprint.house(style, width, width == 15 ? 9 : 7, "spruce", -1);
            String name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
            var chosen = new BlueprintLibrary.Selection(name, plan, true, null, null, true);
            assertSame(chosen, StudioHouses.commission(chosen, List.of("oak")));
            var local = StudioHouses.commission(new BlueprintLibrary.Selection(name, plan), List.of("oak"));
            assertTrue(local.lockedWood());
            assertTrue(local.plan().automatic());
            assertTrue(local.plan().blocks().stream().allMatch(b -> b.item().startsWith("oak_") || b.item().equals("torch")));
            assertSame(local, StudioHouses.commission(local, List.of("spruce")));
            for (int r = 0; r < 4; ++r) {
                var rotated = plan.rotate(r);
                var exact = new BuildLayout(rotated, false, true);
                var bill = StudioMasonry.assigned(rotated, exact);
                assertFalse(bill.isEmpty());
                assertTrue(bill.entrySet().stream().allMatch(e -> e.getKey().item().equals(e.getValue())));
                var cheap = StudioMasonry.assigned(local.plan().rotate(r), new BuildLayout(local.plan().rotate(r), false, true));
                assertTrue(cheap.isEmpty());
            }
        }
    }

    @Test void sharedMaterialsAndConversionsUseOnlyConfirmedInputs() {
        for (String sand : List.of("sand", "red_sand")) {
            String block = sand + "stone";
            var cost = Map.of(cell(0, 0, 0, "oak_planks"), block, cell(0, 3, 0, "oak_stairs"), block + "_stairs");
            var credit = Map.of(sand, 32, "reserved:minecraft:" + sand, 64);
            var empty = StudioMasonry.quote(cost, List.of(), true);
            var gift = new StockRun.Need(0, 0, empty.needs()).match(credit);
            assertEquals(new HomeChest.Gift(sand, 28), gift);
            assertTrue(empty.cells().isEmpty());
            var bag = List.of(new Stack(sand, 28));
            var bid = StudioMasonry.quote(cost, bag, true);
            assertEquals(cost, bid.cells());
            assertEquals(Map.of(block, 7), bid.crafts());
            assertEquals(7, CraftPlan.prepare(block, 7, 2, bag).orElseThrow().size());
            assertTrue(CraftPlan.prepare(block + "_stairs", 1, 3, List.of(new Stack(block, 6))).isPresent());
            assertTrue(CraftPlan.prepare(block + "_slab", 1, 3, List.of(new Stack(block, 3))).isPresent());
            assertFalse(CraftPlan.recipes().contains(block));
        }
    }

    @Test void timberOnlyCrewsNeverReceiveUnpaidStoneCuts() {
        for (String style : StudioHouses.STYLES) for (int width : List.of(7, 11, 15)) for (int turn = 0; turn < 4; turn++) {
            var plan = Blueprint.house(style, width, width == 15 ? 9 : 7, "spruce", turn);
            var timber = StudioHouses.timber(plan);
            var layout = new BuildLayout(timber, false);
            assertTrue(timber.blocks().stream().noneMatch(b -> StudioMasonry.material(b.item())), style + width);
            assertFalse(StudioHouses.masonry(layout.local()).isEmpty(), style + width);
            var bid = StudioMasonry.quote(StudioMasonry.assigned(plan, layout), List.of(new Stack("oak_log", 64)), true);
            assertTrue(bid.cells().isEmpty());
            assertTrue(GalleryRoof.recipes(timber.materials(), List.of()).isEmpty());
        }
    }
}
