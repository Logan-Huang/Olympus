package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrewGiftTest {
    @Test void aDonorWhoComesNoCloserIsGivenUp() {
        var approach = new CrewGift.Approach();
        // Up and down the roof, always some twelve blocks above the other one.
        for (int now = 0; now <= CrewGift.Approach.STALL; now += 10) assertFalse(approach.stalled(12 + now % 3, now));
        assertTrue(approach.stalled(12, CrewGift.Approach.STALL + 1));
    }

    @Test void everyBlockLessBetweenThemStartsTheWaitAgain() {
        var approach = new CrewGift.Approach();
        int now = 40;
        for (double away = 20; away > 4; away -= 1, now += 150) assertFalse(approach.stalled(away, now));
        // Less than a block is no progress.
        assertFalse(approach.stalled(4.5, now));
        assertTrue(approach.stalled(4.5, now + CrewGift.Approach.STALL));
    }

    @Test void afterTheWayRoundTheHouseTheWaitCountsAnew() {
        var approach = new CrewGift.Approach();
        assertFalse(approach.stalled(5, 0));
        // Out of the door on the far side and round, forty blocks and never nearer than those five.
        approach.again(300);
        assertFalse(approach.stalled(6, 301));
        assertFalse(approach.stalled(6, 301 + CrewGift.Approach.STALL));
        assertTrue(approach.stalled(6, 302 + CrewGift.Approach.STALL));
    }

    @Test void aPieceIsNotLostBecauseItsOwnerIsNeededAtTheWall() {
        assertTrue(CrewGift.broke(true, true, false), "it set out and found no way");
        assertFalse(CrewGift.broke(true, true, true), "the wall called it back, and it still has the only chest");
        assertFalse(CrewGift.broke(true, false, false), "it never set out");
        assertFalse(CrewGift.broke(false, true, false));
    }

    @Test void aDonorSaysNoBeforeItSetsOut() {
        assertTrue(CrewGift.refuses(true, false), "it has the last pane and lays that first");
        assertFalse(CrewGift.refuses(false, false));
        // It finds no place for the pane. The boards in the same pack must not wait for that.
        assertFalse(CrewGift.refuses(true, true));
    }

    @Test void whoeverWaitsStepsOutOfACrowdWhileTheDonorIsStillFarOff() {
        assertTrue(CrewGift.stepsOut(10, 20, 0));
        assertFalse(CrewGift.stepsOut(9, 20, 0), "somebody only walks past");
        assertFalse(CrewGift.stepsOut(10, 8, 0), "the donor would find nobody in place");
        assertTrue(CrewGift.stepsOut(10, 20, 1));
        assertFalse(CrewGift.stepsOut(10, 20, 2), "twice will do");
    }

    @Test void nobodyStandsForLongBeforeTheOtherOneStirs() {
        assertEquals(60, CrewGift.patience(false, false));
        // On its way down from the roof.
        assertEquals(300, CrewGift.patience(true, false));
        assertEquals(900, CrewGift.patience(true, true));
        assertTrue(CrewGift.early(false, 61));
        assertTrue(CrewGift.early(true, 17), "the wall waits for that one, and another one is asked at once");
        assertFalse(CrewGift.early(true, 61));
        // The three who are asked in a row cost no more than the one did.
        assertTrue((1 + CrewGift.IGNORED) * CrewGift.HEARD < CrewGift.OPEN);
    }

    @Test void whoeverIsOnItsWayTurnsRoundForSomebodyClose() {
        int rested = CrewGift.AGAIN;
        assertTrue(CrewGift.turns(20, 0, rested));
        // Forty blocks back for somebody, with ten left to its own work, and the other way round.
        assertFalse(CrewGift.turns(40, 10, rested));
        assertTrue(CrewGift.turns(40, 41, rested));
        // Whoever looks for earth may do so for sixteen hundred ticks more. The last brick of a lodge was in such a pack, forty blocks away.
        assertTrue(CrewGift.turns(40, -1, rested));
        // Two who ask in turn would keep it walking to and fro.
        assertFalse(CrewGift.turns(5, 60, rested - 1));
        assertFalse(CrewGift.turns(5, -1, rested - 1));
    }

    @Test void whatADonorWasAtFitsOneFieldOfTheLog() {
        assertEquals("walk to the 'yard'", CrewGift.plain("walk to the \"yard\""));
        assertEquals("one two", CrewGift.plain("one\ntwo"));
        assertEquals(90, CrewGift.plain("x".repeat(200)).length());
    }

    @Test void whatIsInTheAirBetweenTwoPacksIsStillThere() {
        // Eight slabs, on their way, and picked up.
        assertEquals(8, HandOver.flying(8, 0, 8));
        assertEquals(0, HandOver.flying(8, 8, 0));
        // Somebody else has got them. They are in that pack and count there.
        assertEquals(0, HandOver.flying(8, 0, 0));
        // Only five fitted into the pack, and another three of the same kind lay there before.
        assertEquals(3, HandOver.flying(8, 5, 3));
        assertEquals(8, HandOver.flying(8, 0, 11));
        // Nobody saw where they went. The count of the other one tells.
        assertEquals(8, HandOver.flying(8, 0, -1));
        assertEquals(0, HandOver.flying(8, 12, -1));
    }
}
