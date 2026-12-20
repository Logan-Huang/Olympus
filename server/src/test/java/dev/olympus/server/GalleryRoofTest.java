package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GalleryRoofTest {
    @Test void manorRoofUsesMatchedStoneCoursesWhenBothWingsCanPay() {
        var funded = List.of(new Stack("cobbled_deepslate", 64), new Stack("cobbled_deepslate", 64));
        for (String style : StudioHouses.STYLES) for (int turn = 0; turn < 4; turn++) {
            var plan = Blueprint.house(style, 15, 9, "spruce", turn);
            var layout = new BuildLayout(plan, false);
            assertTrue(GalleryRoof.choose(layout, Map.of(), funded, List.of()).isEmpty());
            var tiles = GalleryRoof.choose(layout, Map.of(), funded, funded);
            var paid = layout.stonework(tiles);
            assertEquals(plan.blocks().size(), paid.blocks().size());
            assertFalse(tiles.isEmpty());
            assertTrue(paid.blocks().stream().filter(b -> b.item().endsWith("_stairs") || b.item().endsWith("_slab"))
                    .allMatch(b -> GalleryRoof.tile(b.item())));
        }
        var legacy = new BuildLayout(Blueprint.house("lodge", 15, 9, "spruce", 0), false);
        assertTrue(GalleryRoof.choose(legacy, Map.of(), funded, funded).isEmpty());
    }

    @Test void aTownPlansAnExpandedFootprintAndACraftableRoofBeforeAnyoneOwnsTheStone() {
        assertNull(Settlement.foundingHome(3, 0));
        var hall = Settlement.foundingHome(10, 0);
        assertEquals(11, hall.plan().width());
        assertEquals(7, Settlement.foundingHome(10, 2).plan().width());
        var roof = "cobbled_deepslate";
        var selection = new BlueprintLibrary.Selection("Medieval house", hall.plan(), false, roof);
        assertTrue(selection.preview().materials().getOrDefault(roof + "_stairs", 0) > 0);
        assertFalse(hall.plan().materials().containsKey(roof + "_stairs"));
        var layout = new BuildLayout(hall.plan(), false);
        var tiles = GalleryRoof.intent(layout, roof, true);
        for (int side : List.of(1,2)) {
            var cols = layout.columns(side);
            int missing = GalleryRoof.shortage(tiles, cols, List.of(), roof);
            assertTrue(missing > 0 && missing <= 64);
            assertEquals(1, GalleryRoof.shortage(tiles, cols, slate(missing - 1), roof));
            assertEquals(0, GalleryRoof.shortage(tiles, cols, slate(missing), roof));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new BlueprintLibrary.Selection("Medieval house", hall.plan(), false, "diamond_block"));
    }

    private static List<Stack> slate(int quantity) {
        return List.of(new Stack("cobbled_deepslate", quantity));
    }

    @Test void roofersAgreeOnTheSameProfileInEveryDirectionAndCannotOverdrawTheWallBudget() {
        for (var style : HouseStyle.STYLES) {
            if (!HouseStyle.accepts(style, 11, 7, "birch", 0)) continue;
            for (int turn = 0; turn < 4; ++turn) {
                var layout = new BuildLayout(Blueprint.house(style, 11, 7, "birch", turn), false);
                var stock = List.of(new Stack("cobbled_deepslate", 64), new Stack("cobbled_deepslate", 64));
                var walls = new HashMap<Blueprint.Block, String>();
                for (int side : List.of(1, 2)) walls.putAll(BayHouse.stone(layout.local(), layout.columns(side), stock));
                var roof = GalleryRoof.choose(layout, walls, stock, stock);
                assertFalse(roof.isEmpty());
                assertTrue(roof.keySet().stream().allMatch(b -> b.y() > 2 && b.role() == Blueprint.Role.ROOF));
                assertTrue(GalleryRoof.choose(layout, walls, slate(8), stock).isEmpty());
                assertTrue(GalleryRoof.choose(layout, walls, stock, List.of(new Stack("reserved:minecraft:cobbled_deepslate",64))).isEmpty());
                var checked = new BuildLayout(layout.stonework(roof), false);
                assertEquals(layout.plan().blocks().size(), checked.plan().blocks().size());
                assertTrue(checked.local().blocks().stream().filter(b -> b.item().endsWith("_stairs")
                        || b.item().endsWith("_slab")).allMatch(b -> GalleryRoof.tile(b.item())));
                assertThrows(IllegalArgumentException.class, () -> layout.stonework(Map.of(
                        layout.local().door(), "cobbled_deepslate_stairs")));
            }
        }
    }

    @Test void scarceStoneGivesMatchedEavesAndCraftedLeftoversCountOnlyOnce() {
        var layout = new BuildLayout(Blueprint.house("medieval",11,7,"oak",0), false);
        var limited = GalleryRoof.choose(layout, Map.of(), slate(14), slate(64));
        assertFalse(limited.isEmpty());
        assertTrue(limited.keySet().stream().allMatch(b -> b.x() == 1 || b.x() == 9));
        assertEquals(13, limited.size());
        var cost = Map.of("cobblestone", 4, "cobblestone_stairs", 5, "cobblestone_slab", 7);
        var enough = List.of(new Stack("cobblestone", 13),new Stack("cobblestone_stairs",1),new Stack("cobblestone_slab",1));
        assertTrue(GalleryRoof.supplied(cost, enough));
        assertFalse(GalleryRoof.supplied(cost, enough.subList(0,2)));
        assertEquals(9, GalleryRoof.debit(cost, enough, "cobblestone"));
        assertNull(HouseTimber.choose(new Blueprint.Block(2,3,1,"cobblestone_stairs",Blueprint.Role.ROOF),
                List.of(new Stack("birch_stairs",16))));
    }
}
