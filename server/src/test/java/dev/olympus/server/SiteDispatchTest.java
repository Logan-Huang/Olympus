package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SiteDispatchTest {
    @Test void quickTimberCanReturnEarlyWhileBulkLoadsKeepGathering() {
        assertEquals(4, SiteDispatch.recallAt(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "spruce_log", 32, true)));
        assertEquals(16, SiteDispatch.recallAt(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "spruce_log", 32)));
        assertEquals(8, SiteDispatch.recallAt(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "spruce_log", 8)));
        assertEquals(4, SiteDispatch.recallAt(new SupplyPlan.Load(SupplyPlan.Work.GATHER, "clay_ball", 32)));
    }

    @Test void holdTheLastBatchForTheBenchEvenWhenAnotherSpeciesIsMissing() {
        var need = Map.of("spruce_log", 117, "mangrove_slab", 2);
        assertTrue(SiteDispatch.keepsSlabStock(need, Map.of("mangrove_log", 1)));
        assertTrue(SiteDispatch.keepsSlabStock(need, Map.of("mangrove_planks", 3)));
        assertTrue(SiteDispatch.keepsSlabStock(need, Map.of("mangrove_slab", 1)));
        assertFalse(SiteDispatch.keepsSlabStock(need, Map.of("mangrove_planks", 1, "spruce_log", 1)));
        assertFalse(SiteDispatch.keepsSlabStock(Map.of(), Map.of("mangrove_log", 2)));
    }
}
