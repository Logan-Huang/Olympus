package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.SmeltPlan.Stock;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.olympus.server.SmeltPlan.Material.*;
import static org.junit.jupiter.api.Assertions.*;

final class ProgressionPlanTest {
    @Test void beaconReservesTheOnlyStarAndPlacesItInTheMiddle() {
        var exact = List.of(new Stack("nether_star", 1), new Stack("obsidian", 3), new Stack("glass", 5));
        var plan = CraftPlan.prepare("beacon", 1, 3, exact).orElseThrow().getFirst();
        assertEquals(9, plan.transfers().size());
        assertEquals(new CraftPlan.Transfer(0, 4), plan.transfers().get(4));
        assertTrue(CraftPlan.prepare("beacon", 2, 3, exact).isEmpty());
        assertTrue(CraftPlan.prepare("beacon", 1, 2, exact).isEmpty());
        assertTrue(CraftPlan.prepare("beacon", 1, 3, List.of(new Stack("reserved:minecraft:nether_star", 1),
                new Stack("obsidian", 3), new Stack("glass", 5))).isEmpty());
    }

    @Test void netheriteNeedsFourScrapsAndFourGoldPerBatch() {
        var stock = List.of(new Stack("netherite_scrap", 8), new Stack("gold_ingot", 7));
        var plan = CraftPlan.prepare("netherite_ingot", 1, 3, stock).orElseThrow().getFirst();
        assertEquals(8, plan.transfers().size());
        assertEquals(4, plan.transfers().stream().filter(t -> t.inventorySlot() == 1).count());
        assertTrue(CraftPlan.prepare("netherite_ingot", 2, 3, stock).isEmpty());
        assertTrue(CraftPlan.prepare("netherite_ingot", 1, 3, List.of(new Stack("ancient_debris", 4),
                new Stack("gold_ingot", 4))).isEmpty());
        assertTrue(CraftPlan.prepare("gold_ingot", 1, 3, List.of(new Stack("gold_nugget", 8))).isEmpty());
    }

    @Test void lecternsUseOnlyWoodSlabsAndStandardBooks() {
        assertTrue(CraftPlan.prepare("bookshelf", 1, 3,
                List.of(new Stack("oak_planks", 6), new Stack("enchanted_book", 3))).isEmpty());
        assertTrue(CraftPlan.prepare("lectern", 1, 3,
                List.of(new Stack("stone_slab", 4), new Stack("bookshelf", 1))).isEmpty());
        assertTrue(CraftPlan.prepare("lectern", 2, 3,
                List.of(new Stack("birch_slab", 8), new Stack("bookshelf", 2))).isPresent());
    }

    @Test void debrisAndGoldCannotSubstituteForEachOtherOrFuel() {
        var stock = List.of(new Stock(RAW_GOLD, 4), new Stock(ANCIENT_DEBRIS, 4));
        assertTrue(SmeltPlan.prepare("netherite_scrap", 4, stock).isEmpty());
        var burning = List.of(stock.getFirst(), stock.getLast(), new Stock(COAL, 1));
        assertEquals(List.of(1, 1, 1, 1), SmeltPlan.prepare("netherite_scrap", 4, burning).orElseThrow().inputs());
        assertEquals(List.of(0, 0, 0, 0), SmeltPlan.prepare("gold_ingot", 4, burning).orElseThrow().inputs());
    }
}
