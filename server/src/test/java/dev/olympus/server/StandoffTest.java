package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

final class StandoffTest {
    /** What was left of a lodge: the brick under a post in the east wall, the post, a second log on it, a brick over that, and a door. */
    private static final List<Standoff.Held> LODGE = List.of(new Standoff.Held(9, 4, 40, Standoff.Rule.BELOW), new Standoff.Held(7, 1, 20, Standoff.Rule.BELOW),
            new Standoff.Held(3, 1, 5, Standoff.Rule.CLOSING), new Standoff.Held(5, 0, 90, Standoff.Rule.LENT), new Standoff.Held(8, 2, 21, Standoff.Rule.BELOW));

    @Test void theBrickThatLentItsCellGoesFirst() {
        assertEquals(5, Standoff.next(LODGE, Standoff.AFTER, false).target());
        assertEquals(Standoff.Rule.LENT, Standoff.next(LODGE, Standoff.AFTER, false).rule());
    }

    @Test void nothingGivesWayWhileTheWallStillGrows() {
        assertNull(Standoff.next(LODGE, Standoff.AFTER - 1, false));
        assertNull(Standoff.next(List.of(), 10_000, false));
    }

    @Test void aFreeCellGroundToClearOrABuilderAtABlockGetsMoreTimeButNotForEver() {
        assertNull(Standoff.next(LODGE, Standoff.LONG - 1, true));
        assertEquals(5, Standoff.next(LODGE, Standoff.LONG, true).target());
    }

    @Test void aDoorComesAfterEverythingElseAndLater() {
        var door = LODGE.stream().filter(cell -> cell.rule() == Standoff.Rule.CLOSING).toList();
        assertNull(Standoff.next(door, Standoff.LONG - 1, false));
        assertEquals(3, Standoff.next(door, Standoff.LONG, false).target());
        assertEquals(5, Standoff.next(LODGE, Standoff.LONG, false).target());
    }

    @Test void inOneCourseTheOrderOfThePlanDecides() {
        var course = List.of(new Standoff.Held(1, 3, 8, Standoff.Rule.HIGH), new Standoff.Held(2, 3, 4, Standoff.Rule.BELOW));
        assertEquals(2, Standoff.next(course, Standoff.AFTER, false).target());
    }

    /** Sixty cells that wait for one another at random, in rings as well. Without a rule that gives way most of these houses never end. */
    @Test void noRingOfRulesHoldsAHouseForGood() {
        var random = new Random(26);
        int stuck = 0;
        for (int house = 0; house < 200; house++) {
            int cells = 60;
            var waits = new int[cells];
            for (int t = 0; t < cells; t++) waits[t] = random.nextInt(3) == 0 ? -1 : random.nextInt(cells);
            var laid = new BitSet();
            int opened = 0;
            while (laid.cardinality() < cells) {
                boolean any = false;
                for (int t = 0; t < cells; t++) if (!laid.get(t) && (waits[t] < 0 || waits[t] != t && laid.get(waits[t]))) {
                    laid.set(t);
                    any = true;
                }
                if (any) continue;
                var held = new ArrayList<Standoff.Held>();
                for (int t = laid.nextClearBit(0); t < cells; t = laid.nextClearBit(t + 1)) held.add(new Standoff.Held(t, t / 10, t, Standoff.Rule.BELOW));
                var next = Standoff.next(held, Standoff.AFTER, false);
                assertEquals(laid.nextClearBit(0), next.target());
                laid.set(next.target());
                opened++;
            }
            if (opened > 0) stuck++;
            assertTrue(opened < cells / 2, opened + " of " + cells);
        }
        assertTrue(stuck > 100, "only " + stuck + " houses had a ring");
    }

    @Test void aCellThatNobodyHoldsIsFreeAgain() {
        var taken = new java.util.BitSet();
        taken.set(3);
        taken.set(7);
        taken.set(9);
        var held = new java.util.BitSet();
        held.set(7);
        assertArrayEquals(new int[]{3}, Standoff.ownerless(taken, held, t -> t == 9), "7 has a builder and 9 is kept for the nearest one");
        assertEquals(0, Standoff.ownerless(new java.util.BitSet(), held, t -> false).length);
    }
}
