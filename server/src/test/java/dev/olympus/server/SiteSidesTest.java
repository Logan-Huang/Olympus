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

    /** 59 stones went round the whole house to the side with the level ground, 963 ticks for 48 blocks. */
    @Test void whoComesDownASlopeComesInThere() {
        var slope = new Cell(3, 69, -6);
        var ways = java.util.Set.of(SOUTH, new Cell(3, 64, 12), slope, new Cell(3, 65, -2), new Cell(12, 64, 3));
        assertEquals(slope, SiteSides.gate(ways, TOP, at -> at.z() < -5 || at.z() > 11 || at.x() > 11));
        assertEquals(new Cell(3, 64, 12), SiteSides.gate(ways, new Cell(5, 64, 40), at -> at.z() < -5 || at.z() > 11 || at.x() > 11));
        assertNull(SiteSides.gate(ways, TOP, at -> false), "a bank all round it");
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

    /** The usual place beside the plot for somebody from the north, and where they stand. */
    private static final Cell NORTH = new Cell(3, 64, -3), BANK = new Cell(3, 65, -13);

    private static Cell dry(DistrictLayout.Chart chart) { return SiteSides.dry(0, 0, 6, 6, NORTH, BANK, chart, at -> true); }

    /** At a lake on seed 2 people walked to a place in the water, and could neither swim nor walk there. */
    @Test void aPlaceInTheWaterGivesWayToTheNearestDryGround() {
        assertEquals(new Cell(3, 63, 10), dry((x, z) -> z < 10 ? DistrictLayout.WATER : 63), "the far bank");
        assertEquals(new Cell(9, 64, -3), dry((x, z) -> x < 9 ? DistrictLayout.WATER : 64), "the bank beside it");
    }

    @Test void drySitesKeepTheUsualPlace() {
        assertSame(NORTH, dry((x, z) -> 64));
        assertSame(NORTH, dry((x, z) -> 80), "a bank is the business of level ground");
        assertSame(NORTH, dry((x, z) -> DistrictLayout.UNKNOWN), "nobody has been there");
        assertSame(NORTH, dry((x, z) -> x == NORTH.x() && z == NORTH.z() ? 64 : DistrictLayout.WATER));
        assertSame(NORTH, dry((x, z) -> x == NORTH.x() && z == NORTH.z() ? DistrictLayout.UNKNOWN : 64));
    }

    @Test void withoutDryGroundTheUsualPlaceStays() {
        assertSame(NORTH, dry((x, z) -> DistrictLayout.WATER));
        assertSame(NORTH, dry((x, z) -> x == 3 && z == 10 ? 64 : DistrictLayout.WATER), "a stone in the water");
        assertSame(NORTH, dry((x, z) -> z < 10 ? DistrictLayout.WATER : 72), "a cliff");
        assertSame(NORTH, SiteSides.dry(0, 0, 6, 6, NORTH, BANK, (x, z) -> z < 10 ? DistrictLayout.WATER : 63, at -> false), "somebody else's");
    }
}
