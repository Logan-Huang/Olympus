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

    @Test void aMateOnTheSameStoneOrOnTheRoofIsNoGoal() {
        var mates = List.of(new Mate(2, 0, 1), new Mate(9, 8, 4));
        assertTrue(Ashore.cutOff(2, FEW, mates));
        assertEquals(-1, Ashore.nearest(FEW, mates));
    }
}
