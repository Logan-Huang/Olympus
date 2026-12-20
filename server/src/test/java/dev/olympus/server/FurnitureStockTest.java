package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.Interior.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class FurnitureStockTest {
    private static FurnitureStock.Batch preparation(Kind kind, Stack... stock) {
        return FurnitureStock.next(kind, List.of(stock), true);
    }

    private static ProjectJournal.Entry completed(Blueprint house, String name) {
        return new ProjectJournal.Entry(1, name, "built", -13, 94, 17, house.width(), house.depth(),
                List.of("Atlas", "Ares", "Hermes"), house.blocks(),
                java.util.stream.IntStream.range(0, house.blocks().size()).boxed().toList());
    }

    @Test void onlyAnUnlitCompletedTallHomeNeedsAnInteriorLight() {
        var rustic = Blueprint.house("rustic", 7, 7, "oak", 0);
        var gallery = Blueprint.house("medieval", 11, 7, "oak", 0);
        for (int i = 0; i < 4; i++) {
            assertTrue(FurnitureStock.needsLight(completed(rustic.rotate(i), "Rustic house")));
            assertTrue(FurnitureStock.needsLight(completed(gallery.litColumns(java.util.Set.of()).rotate(i), "Medieval house")));
            assertFalse(FurnitureStock.needsLight(completed(gallery.rotate(i), "Medieval house")));
            assertFalse(FurnitureStock.needsLight(completed(rustic.rotate(i), "Imported cottage")));
        }
        assertFalse(FurnitureStock.needsLight(new ProjectJournal.Entry(1, "Rustic house", "halted",
                -13, 94, 17, 7, 7, List.of("Atlas", "Ares", "Hermes"), rustic.blocks(), List.of(0, 1))));
        assertFalse(FurnitureStock.needsLight(completed(Blueprint.framed(7, 7,
                HouseStyle.generate("rustic", 7, 7, "oak")), "Rustic house")));
        assertFalse(FurnitureStock.needsLight(completed(Blueprint.house("watchtower", 7, 7, "oak", 0), "Watchtower house")));
        assertFalse(FurnitureStock.needsLight(completed(Blueprint.starter("oak", false), "Starter base")));
    }

    @Test void onlyCompletedCompactTallHomesHaveANightstandOption() {
        for (int turn = 0; turn < 4; ++turn) {
            var home = completed(Blueprint.house("rustic", 7, 7, "oak", 0).rotate(turn), "Rustic house");
            assertTrue(FurnitureStock.nightstand(home));
            assertFalse(FurnitureStock.nightstand(completed(Blueprint.house("rustic", 11, 7, "oak", 0).rotate(turn), "Rustic house")));
        }
        var imported = completed(Blueprint.house("rustic", 7, 7, "oak", 0), "Imported house");
        assertFalse(FurnitureStock.nightstand(imported));
    }

    @Test void aWallTorchUsesOnlyPlainTorchesOrARealInventoryRecipe() {
        assertTrue(FurnitureStock.matches(Kind.LIGHT, "torch"));
        assertFalse(FurnitureStock.matches(Kind.LIGHT, "reserved:torch"));
        assertFalse(FurnitureStock.matches(Kind.LIGHT, "soul_torch"));
        var stick = new Stack("stick", 1);
        for (String fuel : List.of("coal", "charcoal")) {
            var coal = new Stack(fuel, 1);
            assertEquals(new FurnitureStock.Batch("torch", 1), FurnitureStock.next(Kind.LIGHT, List.of(coal, stick), false));
            assertEquals(new FurnitureStock.Batch("sticks", 1), FurnitureStock.next(Kind.LIGHT,
                    List.of(coal, new Stack("oak_planks", 2)), false));
            assertEquals(new FurnitureStock.Batch("planks", 1), FurnitureStock.next(Kind.LIGHT,
                    List.of(coal, new Stack("oak_log", 1)), false));
            assertNull(preparation(Kind.LIGHT, coal, new Stack("reserved:stick", 1)));
            assertNull(preparation(Kind.LIGHT, stick, new Stack("reserved:" + fuel, 1)));
        }
        assertNull(preparation(Kind.LIGHT, stick, new Stack("oak_planks", 64)));
    }

    @Test void requiresMatchingWoolAndSufficientBoards() {
        var boards = new Stack("birch_planks", 3);
        var white = new Stack("white_wool", 2);
        assertNull(preparation(Kind.BED, boards, white, new Stack("gray_wool", 1)));
        assertNull(preparation(Kind.BED, boards, white, new Stack("string", 3)));
        assertEquals(new FurnitureStock.Batch("white_wool", 1),
                preparation(Kind.BED, boards, white, new Stack("string", 4)));
        assertEquals(new FurnitureStock.Batch("white_wool", 3),
                preparation(Kind.BED, boards, new Stack("string", 12)));
        assertEquals(new FurnitureStock.Batch("bed", 1),
                preparation(Kind.BED, boards, new Stack("magenta_wool", 3)));
        assertNull(FurnitureStock.next(Kind.BED, List.of(boards, new Stack("magenta_wool", 3)), false));
        assertFalse(FurnitureStock.matches(Kind.BED, "reserved:red_bed"));
    }

    @Test void studioRequiresWhiteBedAndExactSpeciesWithoutMovingSlots() {
        var pack = List.of(new Stack("red_bed", 1), new Stack("pink_wool", 3), new Stack("white_wool", 2),
                new Stack("oak_planks", 3), new Stack("birch_slab", 4), new Stack("string", 4));
        var bed = FurnitureStock.inputs(Kind.BED, pack, "oak");
        assertEquals(pack.size(), bed.size());
        assertEquals(0, FurnitureStock.count(bed, Kind.BED));
        assertEquals(new FurnitureStock.Batch("white_wool", 1), FurnitureStock.next(Kind.BED, bed, true));
        assertEquals(1, FurnitureStock.count(FurnitureStock.inputs(Kind.BED, pack, null), Kind.BED));
        assertEquals(0, FurnitureStock.count(FurnitureStock.inputs(Kind.SHELF, pack, "oak"), Kind.SHELF));
        assertEquals(3, FurnitureStock.count(FurnitureStock.inputs(Kind.FLOOR, pack, "oak"), Kind.FLOOR));
    }

    @Test void resupplyCountsOnlyUnpaidPiecesAndChargesSharedSlabBatchesOnce() {
        var held = java.util.Map.of("spruce_log", 3, "oak_log", 64, "crafting_table", 1,
                "white_wool", 1, "string", 4, "cobblestone", 5, "cobbled_deepslate", 1);
        var need = FurnitureStock.needs(List.of(Kind.PANTRY, Kind.SHELF, Kind.SHELF, Kind.BED, Kind.STOVE),
                held, "spruce");
        assertEquals(4, need.get("spruce_slab"));
        assertEquals(1, need.get("white_wool"));
        assertEquals(4, need.get("string"));
        assertEquals(2, need.get("cobblestone"));
        assertFalse(need.containsKey("spruce_log"));
        assertFalse(need.containsKey("oak_log"));
        assertEquals(5, FurnitureStock.needs(List.of(Kind.PANTRY, Kind.CHEST),
                java.util.Map.of("oak_planks", 1), "oak").get("oak_log"));
    }

    @Test void booksCanBePaidFromCaneAndLeatherInOrder() {
        assertEquals(new FurnitureStock.Batch("paper", 2), preparation(Kind.BOOKCASE,
                new Stack("book", 1), new Stack("leather", 2), new Stack("sugar_cane", 6)));
        assertNull(preparation(Kind.BOOKCASE, new Stack("leather", 2), new Stack("sugar_cane", 9)));
        assertEquals(new FurnitureStock.Batch("book", 3), preparation(Kind.BOOKCASE,
                new Stack("leather", 3), new Stack("paper", 9)));
    }

    @Test void chargesBlockAndWorkstationRecipes() {
        assertNull(preparation(Kind.STOVE, new Stack("stone", 12)));
        assertNull(preparation(Kind.STOVE, new Stack("cobblestone", 7)));
        assertNull(FurnitureStock.next(Kind.STOVE, List.of(new Stack("cobblestone", 8)), false));
        assertEquals("furnace", preparation(Kind.STOVE, new Stack("cobblestone", 4),
                new Stack("cobbled_deepslate", 4)).recipe());
        assertEquals("planks", FurnitureStock.next(Kind.STOVE,
                List.of(new Stack("cobblestone", 8), new Stack("oak_log", 1)), false).recipe());
    }

    @Test void payEightBoardsForAChestAndKeepPersonalStock() {
        assertNull(preparation(Kind.CHEST, new Stack("oak_planks", 7)));
        assertEquals(new FurnitureStock.Batch("chest", 1), preparation(Kind.CHEST,
                new Stack("oak_planks", 5), new Stack("birch_planks", 3)));
        assertEquals(new FurnitureStock.Batch("planks", 1), preparation(Kind.CHEST, new Stack("oak_log", 2)));
        assertNull(HomeChest.spare(List.of(new Stack("wheat_seeds", 64), new Stack("iron_axe", 1),
                new Stack("reserved:oak_log", 64), new Stack("diamond", 64), new Stack("oak_planks", 19),
                new Stack("birch_log", 15), new Stack("cobblestone", 27), new Stack("dirt", 24))));
    }

    @Test void donationsPreferTheLargestSurplusAndKeepAWorkingReserve() {
        var gift = HomeChest.spare(List.of(new Stack("birch_log", 16), new Stack("cobbled_deepslate", 29)));
        assertEquals(new HomeChest.Gift("cobbled_deepslate", 5), gift);
        assertEquals(new HomeChest.Gift("oak_planks", 8), HomeChest.spare(List.of(new Stack("oak_planks", 64))));
        assertEquals(new HomeChest.Gift("spruce_log", 4), HomeChest.spare(List.of(new Stack("spruce_log", 16))));
        assertEquals(new HomeChest.Gift("dirt", 8), HomeChest.spare(List.of(new Stack("dirt", 32))));
    }

    @Test void useSpareRoofJoineryAndOnlyMakeMissingComponents() {
        assertNull(preparation(Kind.PANTRY, new Stack("oak_planks", 8)));
        assertEquals("slab", preparation(Kind.PANTRY, new Stack("oak_planks", 9)).recipe());
        assertEquals("barrel", preparation(Kind.PANTRY, new Stack("oak_planks", 6), new Stack("birch_slab", 2)).recipe());
        assertNull(preparation(Kind.SHELF, new Stack("oak_planks", 2), new Stack("spruce_planks", 1)));
        assertFalse(FurnitureStock.matches(Kind.SHELF, "cobblestone_stairs"));
        assertFalse(FurnitureStock.matches(Kind.SHELF, "spruce_stairs"));
        assertTrue(FurnitureStock.matches(Kind.SHELF, "birch_slab"));
    }

    @Test void installOnlyASpareBenchAndPayForTheBookcaseAndFloor() {
        var one = new Stack("crafting_table", 1);
        var oak = new Stack("oak_planks", 6);
        assertEquals(0, FurnitureStock.count(List.of(one), Kind.BENCH));
        assertEquals(1, FurnitureStock.count(List.of(one, one), Kind.BENCH));
        assertNull(preparation(Kind.BENCH, oak));
        assertEquals("crafting_table", preparation(Kind.BENCH, one, oak).recipe());
        assertNull(preparation(Kind.BOOKCASE, oak, new Stack("book", 2)));
        assertEquals("bookshelf", preparation(Kind.BOOKCASE, oak, new Stack("book", 3)).recipe());
        assertNull(preparation(Kind.FLOOR, new Stack("reserved:oak_log", 12)));
        assertEquals("planks", preparation(Kind.FLOOR, new Stack("spruce_log", 1)).recipe());
        assertEquals(6, FurnitureStock.count(List.of(oak, new Stack("reserved:birch_planks", 12)), Kind.FLOOR));
    }
}
