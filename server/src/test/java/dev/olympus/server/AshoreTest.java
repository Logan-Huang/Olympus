package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.Ashore.Mate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AshoreTest {
    private static final int FEW = 8;

    @Test void aStoneInTheWaterIsLeftForAMateOnTheBank() {
        var mates = List.of(new Mate(9, 0, 12), new Mate(9, 0, 5), new Mate(9, 1, 7));
        assertTrue(Ashore.cutOff(1, FEW, mates));
        assertEquals(1, Ashore.nearest(FEW, mates));
    }

    @Test void whoeverCanWalkAboutStays() { assertFalse(Ashore.cutOff(9, FEW, List.of(new Mate(9, 0, 5)))); }

    @Test void nobodyLeavesWhenAllAreNoBetterOff() {
        assertFalse(Ashore.cutOff(2, FEW, List.of(new Mate(3, 0, 5), new Mate(8, 0, 2))));
        assertFalse(Ashore.cutOff(2, FEW, List.of()));
    }

    @Test void twoOnTheSameSmallIslandAreNoHelpToEachOther() {
        var other = new Mate(3, 0, 1);
        assertFalse(Ashore.cutOff(3, FEW, List.of(other)));
        var withOneOnTheBank = List.of(other, new Mate(9, 0, 6));
        assertTrue(Ashore.cutOff(3, FEW, withOneOnTheBank));
        assertEquals(1, Ashore.nearest(FEW, withOneOnTheBank));
    }

    @Test void fromATreeTopTheMatesBelowAreCloserThanOneOnTheHillside() {
        assertEquals(1, Ashore.nearest(FEW, List.of(new Mate(9, 0, 35), new Mate(9, -5, 13))));
        assertEquals(-1, Ashore.nearest(FEW, List.of(new Mate(9, -9, 13))), "at the bottom of a cliff");
    }

    @Test void aMateOnTheSameStoneOrOnTheRoofIsNoGoal() {
        var mates = List.of(new Mate(2, 0, 1), new Mate(9, 8, 4));
        assertTrue(Ashore.cutOff(2, FEW, mates));
        assertEquals(-1, Ashore.nearest(FEW, mates));
    }

    /** bot16 on a stone at 148,62,222, the mate on the sand at 149,63,221. */
    @Test void aMateRightBesideTheStoneIsStillAWalk() {
        assertTrue(Ashore.near(Math.sqrt(2)) < Math.sqrt(2));
        assertEquals(2.5, Ashore.near(12));
    }
}
