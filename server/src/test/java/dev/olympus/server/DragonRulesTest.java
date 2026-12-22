package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class DragonRulesTest {
    @Test
    void elevationLandsTheArcOnTheTarget() {
        for (double[] shot : new double[][]{{20, 0}, {30, 25}, {18, 38}, {40, -6}, {50, 30}}) {
            double pitch = DragonRules.elevation(shot[0], shot[1]);
            assertFalse(Double.isNaN(pitch), "no arc for " + shot[0] + "," + shot[1]);
            assertEquals(shot[1], DragonRules.heightAt(shot[0], pitch), 0.05);
            assertTrue(DragonRules.flightTicks(shot[0], pitch) < 40);
        }
        assertTrue(Math.toDegrees(DragonRules.elevation(16, 40)) > 45);
        assertTrue(Double.isNaN(DragonRules.elevation(200, 60)), "far beyond an arrow's reach");
        assertTrue(Math.toDegrees(DragonRules.elevation(30, 10)) < 30);
    }

    @Test
    void boundsLeaveSafetyMargin() {
        assertFalse(DragonRules.safeRange(DragonRules.BLAST + 1));
        assertTrue(DragonRules.safeRange(14));
        assertTrue(DragonRules.safeRange(62));
        assertFalse(DragonRules.safeRange(63));
        assertFalse(DragonRules.safeRange(Double.NaN));
    }

    @Test
    void knockbackRequiresAStableLandingAndHealthReserve() {
        var footing = new DragonRules.Footing();
        assertEquals(DragonRules.Footing.State.READY, footing.check(true, 20));
        for (int i = 0; i < 2; i++) {
            assertEquals(DragonRules.Footing.State.WAIT, footing.check(false, 14));
            for (int n = 0; n < 4; n++) assertEquals(DragonRules.Footing.State.WAIT, footing.check(true, 14));
        }
        assertEquals(DragonRules.Footing.State.READY, footing.check(true, 14));
        for (int n = 0; n < 40; n++) assertEquals(DragonRules.Footing.State.WAIT, footing.check(false, 14));
        assertEquals(DragonRules.Footing.State.LOST, footing.check(false, 14));
        assertEquals(DragonRules.Footing.State.LOST, new DragonRules.Footing().check(true, 10));
    }

    @Test
    void explicitCrystalOrdersOnly() {
        assertEquals(WorkOrder.END_CRYSTALS, WorkOrder.named("end_crystals"));
        assertEquals(WorkOrder.END_CRYSTALS, WorkOrder.parse("please shoot the end crystals!"));
        assertEquals(WorkOrder.END_CRYSTALS, WorkOrder.parse("Can you take out the exposed dragon crystals?"));
        assertNull(WorkOrder.parse("what happens if we shoot the end crystals?"));
        assertNull(WorkOrder.parse("shoot the end crystals and attack Sam"));
        assertNull(WorkOrder.parse("break crystals"));
    }
}
