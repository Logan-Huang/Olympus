package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FirstAxeTest {
    @Test void aLongTripStopsAtTheFirstTree() {
        assertEquals(FirstAxe.LOGS, FirstAxe.leg(16, false));
        assertEquals(FirstAxe.LOGS, FirstAxe.leg(FirstAxe.TRIP, false));
    }

    @Test void aShortTripOrAnArmedWorkerIsNotSplit() {
        assertEquals(5, FirstAxe.leg(5, false));
        assertEquals(16, FirstAxe.leg(16, true));
    }

    @Test void theFirstTreeCoversTableHandlesAndHead() {
        assertEquals(new CombatPlan.Arms("wooden_axe", 3, true), FirstAxe.order(FirstAxe.LOGS, 0, 0, 0, 0));
        assertNull(FirstAxe.order(FirstAxe.LOGS - 1, 0, 0, 0, 0));
    }

    @Test void carriedPartsAreUsedFirst() {
        assertEquals(new CombatPlan.Arms("wooden_axe", 0, false), FirstAxe.order(0, 3, 2, 0, 1));
        assertEquals(new CombatPlan.Arms("stone_axe", 0, false), FirstAxe.order(0, 0, 2, 3, 1));
        assertEquals(new CombatPlan.Arms("stone_axe", 1, true), FirstAxe.order(1, 0, 1, 3, 1));
        assertNull(FirstAxe.order(0, 2, 2, 0, 1));
    }

    @Test void theSameLogsPayForThePickaxeToo() {
        // Three logs, less a table, two sticks and the axe's head. Four sticks come out of two boards.
        assertEquals(new CombatPlan.Arms("wooden_pickaxe", 0, false), FirstAxe.pick(0, 12 - 4 - 2 - 3, 4 - 2, 0, 1));
        assertEquals(new CombatPlan.Arms("stone_pickaxe", 0, false), FirstAxe.pick(0, 0, 2, 3, 1));
        assertNull(FirstAxe.pick(0, 2, 2, 0, 1));
    }
}
