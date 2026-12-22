package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShieldRunTest {
    @Test void oneIngotForEachBuilderWithoutAShield() {
        assertEquals(3, ArmorPlan.shields(3, 7));
        assertEquals(2, ArmorPlan.shields(4, 2));
        assertEquals(5, ArmorPlan.shields(9, 20), "one trip serves five");
    }

    @Test void aSingleIngotIsOnlyWorthTheClimbForTheLastOne() {
        assertEquals(0, ArmorPlan.shields(4, 1));
        assertEquals(1, ArmorPlan.shields(1, 1));
        assertEquals(0, ArmorPlan.shields(0, 8));
        assertEquals(0, ArmorPlan.shields(2, 0));
    }

    @Test void boardsForTheShieldAndATableIfNoneIsNear() {
        assertEquals(3, ShieldKit.batches(0, false));
        assertEquals(2, ShieldKit.batches(0, true));
        assertEquals(0, ShieldKit.batches(6, true));
        assertEquals(1, ShieldKit.batches(6, false));
    }
}
