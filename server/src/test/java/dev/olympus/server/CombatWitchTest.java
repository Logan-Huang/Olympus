package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombatWitchTest {
    @Test void extraSlotsCannotRecruitAnotherBareKiterAtPotionRange() {
        for (int bare : new int[]{1, 2}) {
            assertFalse(CombatPlan.assigned(1.8, 0, bare, 0, false, false));
            assertTrue(CombatPlan.assigned(1.8, 0, bare, 0, false, true));
        }
        assertFalse(Combat.canAnswerWitch(17.6, false));
        assertFalse(Combat.canAnswerWitch(5.82, false));
    }

    @Test void allowARealCounterOrAWorkerWhoCanArm() {
        assertTrue(Combat.canAnswerWitch(2.59, false));
        assertFalse(Combat.canAnswerWitch(2.6, false));
        assertTrue(Combat.canAnswerWitch(17.6, true));
        assertTrue(CombatPlan.assigned(1.8, 0, 1, 0, true, true));
    }
}
