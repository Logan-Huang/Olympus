package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CopperGridTest {
    @Test void noBlockHoldsAnotherUp() {
        var cells = CopperGrid.CELLS;
        assertEquals(21, cells.size());
        for (var a : cells) for (var b : cells) if (a != b)
            assertTrue(Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) > 4, a + " and " + b);
    }

    @Test void laterStagesServeAnEarlierOrder() {
        assertEquals(0, CopperGrid.stage("copper_block"));
        assertEquals(2, CopperGrid.stage("weathered_copper_door"));
        for (var other : new String[]{"waxed_copper_block", "copper", "exposed_cut_copper", "exposed_lightning_rod", "oxidized_copper_chest", "stone"})
            assertEquals(-1, CopperGrid.stage(other), other);
        assertEquals("copper_block", CopperGrid.base("oxidized_copper"));
        assertTrue(CopperGrid.ripe("weathered_copper", "exposed_copper"), "an axe takes it back");
        assertFalse(CopperGrid.ripe("exposed_copper", "weathered_copper"));
        assertFalse(CopperGrid.ripe("oxidized_copper_bars", "exposed_copper"));
        assertFalse(CopperGrid.ripe("copper_block", "copper_block"), "bright copper is crafted");
    }

    @Test void copperOfEveryAgeIsAnOrderNow() {
        var sources = FieldMaterials.sources();
        assertEquals(3 * CopperGrid.BASES.size(), CopperGrid.aged().size());
        assertTrue(sources.containsAll(CopperGrid.aged()));
        for (var aged : CopperGrid.aged()) {
            assertTrue(CopperGrid.stage(aged) > 0, aged);
            assertFalse(sources.contains(CopperGrid.base(aged)), "that one is crafted");
        }
        assertEquals(1, CopperGrid.yards(8));
        assertEquals(3, CopperGrid.yards(500));
    }
}
