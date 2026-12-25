package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class SiteSidesTest {
    /** Seven blocks square. North of it is the bank. */
    private final SiteSides sides = new SiteSides(0, 0, 6, 6, 64);
    private static final Cell TOP = new Cell(3, 72, -3), SOUTH = new Cell(3, 64, 9);

    @Test void theWayLeadsToTheNearestLevelGround() {
        assertEquals(new Cell(-3, 64, 3), sides.level(new Cell(-2, 72, -30), at -> at.z() >= 3, at -> 0));
        assertNull(sides.level(TOP, at -> false, at -> 0), "Nobody has seen any");
    }

    @Test void afterAnAttemptInVainComesAnotherSide() {
        assertEquals(SOUTH, sides.level(TOP, at -> at.z() == 9, at -> 0));
        assertNotEquals(SOUTH, sides.level(TOP, at -> at.z() == 9, at -> 0));
        assertNotEquals(SOUTH, sides.level(TOP, at -> at.z() == 9, at -> 0));
        assertNull(sides.level(TOP, at -> at.z() == 9, at -> 0));
    }

    /** 25 builders came from one side, and each of them went to the same place. */
    @Test void aCrewSpreadsOverTheSides() {
        var there = new HashMap<Cell, Integer>();
        for (int i = 0; i < 25; i++) there.merge(new SiteSides(0, 0, 25, 13, 64)
                .level(new Cell(3 + i / 4, 72, -30), at -> at.z() > 0, at -> there.getOrDefault(at, 0)), 1, Integer::sum);
        assertTrue(there.size() >= 4, there::toString);
        assertTrue(there.values().stream().allMatch(n -> n <= 9), there::toString);
    }

    @Test void fromABankWithNothingInViewItIsTheFarSide() {
        assertEquals(9, sides.across(TOP).z());
        assertEquals(9, sides.across(TOP).z());
        assertEquals(9, sides.across(TOP).z());
        assertEquals(3, sides.across(TOP).z());
    }

    @Test void everySideHasItsTurnBeforeOneComesAgain() {
        for (int round = 0; round < 3; round++) {
            var seen = new HashSet<Cell>();
            for (int i = 0; i < 8; i++) {
                var side = i % 2 == 0 ? sides.across(TOP) : sides.level(TOP, at -> true, at -> 0);
                assertTrue(seen.add(side), side + " twice");
                assertTrue(side.x() == -3 || side.x() == 9 || side.z() == -3 || side.z() == 9);
            }
        }
    }
}
