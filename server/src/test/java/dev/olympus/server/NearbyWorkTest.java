package dev.olympus.server;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class NearbyWorkTest {
    private static final int HELD = 3, FETCH = 0;

    @Test void aRepeatedlyMissedRoofStairStillBeatsFetchingAnUnfundedWall() {
        int stair = NearbyWork.priority(true, false, false, false);
        assertEquals(HELD, stair);
        assertTrue(NearbyWork.better(NearbyWork.band(18, 65, stair >= 2), stair, 30,
                NearbyWork.band(13, 0, false), FETCH, 1));
        assertEquals(0, NearbyWork.priority(false, true, false, false));
        assertEquals(2, NearbyWork.priority(false, true, false, true));
    }

    @Test void whatThePackPaysForComesBeforeATripForTheWall() {
        int wall = NearbyWork.band(5, 0, false), roof = NearbyWork.band(9, 0, true);
        assertTrue(NearbyWork.better(roof, HELD, 1, wall, FETCH, 20));
        assertFalse(NearbyWork.better(wall, FETCH, 20, roof, HELD, 1));
        // With the material for both the wall goes first.
        assertTrue(NearbyWork.better(NearbyWork.band(5, 0, true), HELD, 20, roof, HELD, 1));
        assertTrue(NearbyWork.better(wall, FETCH, 20, NearbyWork.band(9, 0, false), FETCH, 1));
    }

    @Test void withinABandThePackCountsAndThenTheWay() {
        assertTrue(NearbyWork.better(1, HELD, 20, 1, FETCH, 1));
        assertTrue(NearbyWork.better(1, HELD, 2, 1, HELD, 3));
        assertFalse(NearbyWork.better(1, HELD, 3, 1, HELD, 3));
    }

    @Test void aCellMissedAgainAndAgainLetsTheNextBandGoAhead() {
        assertEquals(1, NearbyWork.band(4, 2, true));
        assertEquals(2, NearbyWork.band(4, 3, true));
        // Then it ranks with the band above, not behind the whole house.
        assertTrue(NearbyWork.better(NearbyWork.band(4, 3, true), HELD, 1, NearbyWork.band(12, 0, true), HELD, 1));
    }

    @Test void aBeamNeedsTheBlockAtItsEndAndNotThePostUnderIt() {
        assertEquals("east west", serving("oak_log[axis=x]"));
        assertEquals("down up", serving("oak_log[axis=y]"));
        assertEquals("east", serving("end_rod[facing=west]"));
    }

    @Test void halvesComeFromTheSideOrFromTheirOwnEnd() {
        assertEquals("east north south up west", serving("oak_slab[type=top]"));
        assertEquals("down east north south west", serving("oak_slab[type=bottom]"));
        assertEquals("down east north south up west", serving("stone"));
        // Nobody looks north and clicks the block to the south.
        assertEquals("east north up west", serving("oak_stairs[facing=north,half=top]"));
    }

    private static String serving(String state) {
        var want = ClickBench.state(state);
        return Stream.of(Direction.values()).filter(side -> NearbyWork.serves(want, side)).map(Direction::toString).sorted().collect(Collectors.joining(" "));
    }

    @Test void aMissedCellRestsLongerEachTimeUpToTwoMinutes() {
        assertEquals(300, NearbyWork.pause(1));
        assertEquals(600, NearbyWork.pause(2));
        assertEquals(2400, NearbyWork.pause(4));
        assertEquals(2400, NearbyWork.pause(400));
    }

    @Test void noBandHoldsTheWholeCrew() {
        assertFalse(NearbyWork.crowded(1, 2));
        assertFalse(NearbyWork.crowded(13, 21));
        assertTrue(NearbyWork.crowded(14, 21));
        assertTrue(NearbyWork.crowded(2, 3));
    }

    @Test void theOneOnTheRoofWithTheBlockGoesFirst() {
        // On the ground with one, too: the climb is for nothing.
        assertTrue(NearbyWork.leaves(true, 10, 0, 12, 0));
        assertFalse(NearbyWork.leaves(true, 10, 12, 0, 0));
        // Both on the same floor: whoever comes first.
        assertFalse(NearbyWork.leaves(true, 10, 9, 11, 0));
        assertFalse(NearbyWork.leaves(true, 1, 0, 3, 0));
    }

    @Test void nobodyAsksForABlockThatItsOwnerCanLay() {
        assertTrue(NearbyWork.leaves(false, 10, 0, 12, 0));
        assertTrue(NearbyWork.leaves(false, 10, 10, 0, 1));
        // The owner has missed it twice. Now somebody else may have it brought.
        assertFalse(NearbyWork.leaves(false, 10, 0, 12, 2));
        assertFalse(NearbyWork.leaves(true, 10, 0, 12, 2));
    }

    @Test void anOccupiedCellRestsLongerOnceNobodyIsJustPassing() {
        assertEquals(60, NearbyWork.room(0));
        assertEquals(60, NearbyWork.room(NearbyWork.ROOM));
        assertEquals(NearbyWork.ROOM, NearbyWork.room(NearbyWork.ROOM + 1));
    }

    @Test void anythingBeatsNothing() {
        assertTrue(NearbyWork.better(40, FETCH, 1e9, Integer.MAX_VALUE, -1, Double.MAX_VALUE));
    }

    @Test void theBlockGoesToWhoeverHasThePieceWhileAnotherIsOutForOne() {
        assertTrue(NearbyWork.takes(true, false, true));
        // On the way up with it, or away for the earth to stand on.
        assertFalse(NearbyWork.takes(false, true, true));
        assertFalse(NearbyWork.takes(true, true, true));
        // The door in the loft.
        assertTrue(NearbyWork.takes(false, true, false));
        // At the bench or at the wall just now, without the piece in the pack for a moment.
        assertFalse(NearbyWork.takes(false, false, true));
    }

    @Test void aClaimWithoutAPieceCountsForNothing() {
        assertTrue(NearbyWork.hollow(false, false));
        assertFalse(NearbyWork.hollow(true, false));
        // A mate is on the way with it.
        assertFalse(NearbyWork.hollow(false, true));
    }

    @Test void whoeverFindsNoPlaceThreeTimesLeavesTheBlockToOthers() {
        assertTrue(NearbyWork.getsOn(0));
        assertTrue(NearbyWork.getsOn(NearbyWork.PATIENCE - 1), "from the next spot it may work");
        assertFalse(NearbyWork.getsOn(NearbyWork.PATIENCE));
        // Then the panes in its pack stop counting, and somebody makes new ones. As the one at work on it, it counted for good.
        var spares = new SparePieces();
        int now = 5000, idle = CrewStock.SOON + 1;
        assertTrue(spares.counts("bot23 glass", NearbyWork.getsOn(2), idle, now));
        assertFalse(spares.counts("bot23 glass", NearbyWork.getsOn(3), idle, now));
        assertTrue(spares.counts("bot23 glass", NearbyWork.getsOn(3), CrewStock.SOON, now), "a mate may still get them from there");
    }

    @Test void whoeverStandsInTheLastCellIsAskedAtOnce() {
        assertTrue(NearbyWork.asks(0, true));
        assertFalse(NearbyWork.asks(NearbyWork.ROOM, false), "it may just be passing");
        assertTrue(NearbyWork.asks(NearbyWork.ROOM + 1, false));
    }
}
