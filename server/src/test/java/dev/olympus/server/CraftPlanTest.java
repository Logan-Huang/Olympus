package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.CraftPlan.Transfer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class CraftPlanTest {
    @Test void oneVillageBaleMakesNineWheatThenThreeLoavesAtABench() {
        var bale = List.of(new Stack("hay_block", 1));
        assertTrue(CraftPlan.kitRecipe("unpack_hay"));
        assertFalse(CraftPlan.recipes().contains("unpack_hay"));
        assertTrue(CraftPlan.prepare("unpack_hay", 2, 2, bale).isEmpty());
        var wheat = CraftPlan.prepare("unpack_hay", 1, 2, bale).orElseThrow().getFirst();
        assertEquals("wheat", wheat.output());
        assertEquals(9, wheat.amount());
        var loose = List.of(new Stack(wheat.output(), wheat.amount()));
        assertTrue(CraftPlan.prepare("bread", 3, 2, loose).isEmpty());
        assertEquals(3, CraftPlan.prepare("bread", 3, 3, loose).orElseThrow().size());
        assertTrue(CraftPlan.prepare("bread", 4, 3, loose).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"coal,coal", "redstone,redstone", "lapis,lapis_lazuli"})
    void reversibleMineralBlocksUseNineOrdinaryItems(String block, String loose) {
        var pieces = List.of(new Stack(loose, 8), new Stack(loose, 1));
        String recipe = block + "_block";
        assertTrue(CraftPlan.prepare(recipe, 1, 2, pieces).isEmpty());
        assertTrue(CraftPlan.prepare(recipe, 2, 3, pieces).isEmpty());
        var compact = CraftPlan.prepare(recipe, 1, 3, pieces).orElseThrow().getFirst();
        assertEquals(recipe, compact.output());
        assertEquals(9, compact.transfers().size());
        var unpack = CraftPlan.prepare("unpack_" + block, 1, 2, List.of(new Stack(recipe, 1))).orElseThrow().getFirst();
        assertEquals(loose, unpack.output());
        assertEquals(9, unpack.amount());
        assertFalse(CraftPlan.recipes().contains(recipe));
    }

    @ParameterizedTest
    @CsvSource({
            "oak_log,oak_planks,4", "stripped_dark_oak_wood,dark_oak_planks,4",
            "stripped_pale_oak_log,pale_oak_planks,4", "poplar_wood,poplar_planks,4",
            "mangrove_log,mangrove_planks,4", "spruce_log,spruce_planks,4",
            "acacia_log,acacia_planks,4", "cherry_log,cherry_planks,4",
            "birch_log,birch_planks,4", "jungle_log,jungle_planks,4",
            "stripped_crimson_hyphae,crimson_planks,4", "warped_stem,warped_planks,4",
            "bamboo_block,bamboo_planks,2", "stripped_bamboo_block,bamboo_planks,2"
    })
    void matchesVanillaWoodFamilies(String raw, String plank, int count) {
        var result = CraftPlan.prepare("planks", 1, 2, List.of(new Stack(raw, 1))).orElseThrow();
        assertEquals(List.of(new CraftPlan(plank, count, List.of(new Transfer(0, 0)))), result);
    }

    @Test void reservesAcrossStacksAndRejectsShortBatchesBeforeAnyCraft() {
        var stock = List.of(new Stack("oak_log", 2), Stack.EMPTY, new Stack("birch_wood", 1));
        var plans = CraftPlan.prepare("planks", 3, 2, stock).orElseThrow();
        assertEquals(List.of("oak_planks", "oak_planks", "birch_planks"),
                plans.stream().map(CraftPlan::output).toList());
        assertEquals(2, plans.getLast().transfers().getFirst().inventorySlot());
        assertTrue(CraftPlan.prepare("planks", 4, 2, stock).isEmpty());
        assertEquals(2, stock.getFirst().count());
    }

    @Test void sticksUseTheActualMenuStride() {
        var stock = List.of(new Stack("spruce_planks", 1), new Stack("birch_planks", 1));
        for (int size : new int[] {2, 3}) {
            var sticks = CraftPlan.prepare("sticks", 1, size, stock).orElseThrow().getFirst();
            assertEquals(List.of(new Transfer(0, 0), new Transfer(1, size)), sticks.transfers());
            assertEquals("stick", sticks.output());
            assertEquals(4, sticks.amount());
        }
    }

    @Test void doorsCannotMixPlankSpecies() {
        var mixed = List.of(new Stack("oak_planks", 4), new Stack("birch_planks", 2));
        assertTrue(CraftPlan.prepare("door", 1, 3, mixed).isEmpty());
        var enough = List.of(new Stack("oak_planks", 2), new Stack("birch_planks", 6));
        var door = CraftPlan.prepare("door", 1, 3, enough).orElseThrow().getFirst();
        assertEquals("birch_door", door.output());
        assertEquals(3, door.amount());
        assertTrue(CraftPlan.prepare("oak_door", 1, 3, enough).isEmpty());
        assertTrue(CraftPlan.prepare("door", 1, 2, enough).isEmpty());
    }

    @Test void toolsNeedTableAndEnoughDistinctMaterials() {
        var stock = List.of(new Stack("stick", 2), new Stack("cobblestone", 2), new Stack("blackstone", 1));
        assertTrue(CraftPlan.prepare("stone_pickaxe", 1, 2, stock).isEmpty());
        assertTrue(CraftPlan.prepare("stone_pickaxe", 1, 3, stock.subList(0, 2)).isEmpty());
        var plan = CraftPlan.prepare("stone_pickaxe", 1, 3, stock).orElseThrow().getFirst();
        assertEquals(List.of(new Transfer(1, 0), new Transfer(1, 1), new Transfer(2, 2),
                new Transfer(0, 4), new Transfer(0, 7)), plan.transfers());
        assertTrue(CraftPlan.prepare("wooden_pickaxe", 1, 3, stock).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "minecraft:oak_log", "reserved:minecraft:oak_log", "oak_planks",
            "oak_stem", "crimson_log", "fake_log", "bamboo", "oak_log /op"})
    void rejectsForeignOrModifiedInputs(String id) {
        assertTrue(CraftPlan.prepare("planks", 1, 2, List.of(new Stack(id, 1))).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"boots,4,0", "helmet,5,0", "leggings,7,0", "chestplate,8,0", "pickaxe,3,2", "sword,2,1"})
    void diamondKitDebitsRawGemsAndLeavesTheControllerCatalogueAlone(String piece, int gems, int sticks) {
        String recipe = "diamond_" + piece;
        assertTrue(CraftPlan.kitRecipe(recipe));
        assertFalse(CraftPlan.recipes().contains(recipe));
        var stock = List.of(new Stack("diamond", gems), new Stack("stick", sticks));
        var plan = CraftPlan.prepare(recipe, 1, 3, stock).orElseThrow().getFirst();
        assertEquals(recipe, plan.output());
        assertEquals(gems + sticks, plan.transfers().size());
        assertTrue(CraftPlan.prepare(recipe, 1, 3,
                List.of(new Stack("diamond", gems - 1), new Stack("stick", sticks))).isEmpty());
    }

    @Test void onlyAllowlistedAndBoundedRequests() {
        var stock = List.of(new Stack("oak_log", 64));
        assertTrue(CraftPlan.prepare("planks", 64, 2, stock).isPresent());
        assertTrue(CraftPlan.prepare("planks", 65, 2, stock).isEmpty());
        assertTrue(CraftPlan.prepare("planks", 0, 2, stock).isEmpty());
        assertTrue(CraftPlan.prepare("planks", -1, 2, stock).isEmpty());
        assertTrue(CraftPlan.prepare("planks", 1, 4, stock).isEmpty());
        assertTrue(CraftPlan.prepare("minecraft:planks", 1, 2, stock).isEmpty());
        assertTrue(CraftPlan.prepare("/give", 1, 2, stock).isEmpty());
    }

    @Test void advertisedRecipesProduceKnownItemsWithDistinctInBoundsCells() {
        var materials = CraftPlan.materials();
        var inventory = materials.stream().map(id -> new Stack(id, 64)).toList();
        assertTrue(CraftPlan.recipes().size() < 128);
        for (String recipe : CraftPlan.recipes()) {
            int size = CraftPlan.fits(recipe, 2) ? 2 : 3;
            var batch = CraftPlan.prepare(recipe, 1, size, inventory);
            assertTrue(batch.isPresent(), recipe);
            var plan = batch.orElseThrow().getFirst();
            assertTrue(materials.contains(plan.output()), recipe);
            assertFalse(plan.transfers().isEmpty(), recipe);
            assertEquals(plan.transfers().size(), plan.transfers().stream().map(Transfer::cell).distinct().count(), recipe);
            for (var transfer : plan.transfers()) assertTrue(transfer.cell() >= 0 && transfer.cell() < size * size, recipe);
        }
    }

    @ParameterizedTest
    @CsvSource({"boat,5,0,1", "stairs,6,0,4", "slab,3,0,6", "fence,4,2,3", "fence_gate,2,4,1",
            "sign,6,1,3", "trapdoor,6,0,2", "pressure_plate,2,0,1", "button,1,0,1"})
    void woodenBuildingMaterialsKeepTheSpecies(String recipe, int planks, int sticks, int amount) {
        var exact = List.of(new Stack("spruce_planks", planks), new Stack("stick", sticks));
        var plan = CraftPlan.prepare(recipe, 1, 3, exact).orElseThrow().getFirst();
        assertEquals("spruce_" + recipe, plan.output());
        assertEquals(planks + sticks, plan.transfers().size());
        assertEquals(amount, plan.amount());
        if (planks > 1) {
            var mixed = List.of(new Stack("spruce_planks", planks - 1), new Stack("birch_planks", 1),
                    new Stack("stick", sticks));
            assertTrue(CraftPlan.prepare(recipe, 1, 3, mixed).isEmpty());
        }
    }

    @Test void bambooBuildsARaftAndNetherWoodCannotMakeBoats() {
        var stock = List.of(new Stack("warped_planks", 5), new Stack("bamboo_planks", 5));
        assertEquals("bamboo_raft", CraftPlan.prepare("boat", 1, 3, stock).orElseThrow().getFirst().output());
        assertTrue(CraftPlan.prepare("boat", 1, 3, stock.subList(0, 1)).isEmpty());
        assertTrue(CraftPlan.prepare("oak_boat", 1, 3, stock).isEmpty());
    }

    @Test void bedsNeedMatchingWoolButAcceptMixedPlanks() {
        var stock = List.of(new Stack("light_blue_wool", 2), new Stack("red_wool", 1),
                new Stack("oak_planks", 2), new Stack("spruce_planks", 1), new Stack("light_blue_wool", 1));
        assertTrue(CraftPlan.prepare("bed", 1, 3, stock.subList(0, 4)).isEmpty());
        assertTrue(CraftPlan.prepare("red_bed", 1, 3, stock).isEmpty());
        var bed = CraftPlan.prepare("bed", 1, 3, stock).orElseThrow().getFirst();
        assertEquals("light_blue_bed", bed.output());
        assertEquals(List.of(0, 0, 4, 2, 2, 3), bed.transfers().stream().map(Transfer::inventorySlot).toList());
        assertEquals(bed, CraftPlan.prepare("light_blue_bed", 1, 3, stock).orElseThrow().getFirst());
    }

    @Test void shieldAndLanternUseTheRightCenterMaterials() {
        var shield = CraftPlan.prepare("shield", 1, 3, List.of(new Stack("oak_planks", 6),
                new Stack("iron_ingot", 1))).orElseThrow().getFirst();
        assertEquals(new Transfer(1, 1), shield.transfers().get(1));
        var lantern = CraftPlan.prepare("lantern", 1, 3, List.of(new Stack("iron_nugget", 8),
                new Stack("torch", 1))).orElseThrow().getFirst();
        assertEquals(new Transfer(1, 4), lantern.transfers().get(4));
        assertTrue(CraftPlan.prepare("stone_bricks", 1, 2, List.of(new Stack("cobblestone", 4))).isEmpty());
        assertEquals(16, CraftPlan.prepare("glass_pane", 1, 3, List.of(new Stack("glass", 6)))
                .orElseThrow().getFirst().amount());
    }
}
