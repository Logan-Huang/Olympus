package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class PackedRationTest {
    private static final Cell FEET = new Cell(40, 8);

    @Test void idleShelfAndBothMissedForageTurnsAreEligibleAfterTheGracePeriod() {
        var grove = new Walk(new BlockPos(34, 67, 4), 2.25);
        assertTrue(PackedRation.eligible(0, 2705, null, false));
        assertTrue(PackedRation.eligible(0, 2842, grove, true));
        assertTrue(PackedRation.eligible(0, 3042, grove, true));
        assertFalse(PackedRation.eligible(0, 399, null, false));
        assertTrue(PackedRation.eligible(0, 400, null, false));
        assertFalse(PackedRation.eligible(4, 2842, grove, true));
    }

    @Test void ordinaryWalksAndNonWalkTasksNeverYieldForAPackPayment() {
        assertFalse(PackedRation.eligible(0, 2842, new Walk(new BlockPos(43, 67, 8), 2), false));
        assertFalse(PackedRation.eligible(0, 2842, new BuildRow.Settle(), true));
    }

    @Test void slotTwentyTwoOpensBeforeThePortableTableIsBack() {
        var job = new BuildRow.Settle();
        var payment = new RecoverySearch.PackPayment(job, 0);
        assertFalse(payment.freedRoom(job, Skill.Outcome.RUNNING, 4, -1));
        assertFalse(payment.freedRoom(job, Skill.Outcome.RUNNING, 8, 22));
        assertFalse(payment.freedRoom(job, Skill.Outcome.FAILED, 8, 22));
        assertTrue(payment.freedRoom(job, Skill.Outcome.SUCCESS, 8, 22));
    }

    @Test void onlyTheAssignedCraftWithNewArrowsAndRoomCanReopenTheSearch() {
        var job = new BuildRow.Settle();
        var payment = new RecoverySearch.PackPayment(job, 12);
        assertFalse(payment.freedRoom(new BuildRow.Settle(), Skill.Outcome.SUCCESS, 16, 22));
        assertFalse(payment.freedRoom(job, Skill.Outcome.SUCCESS, 12, 22));
        assertFalse(payment.freedRoom(job, Skill.Outcome.SUCCESS, 16, -1));
        assertTrue(payment.freedRoom(job, Skill.Outcome.SUCCESS, 16, 0));
    }

    @Test void visibleBreadThreeEastNeedsAllFourObservedTreadsIncludingThePatients() {
        var loaf = new Cell(43, 8);
        var lane = new ArrayList<Cell>();
        assertTrue(PackedRation.clear(FEET, loaf, lane::add));
        assertEquals(List.of(FEET, new Cell(41, 8), new Cell(42, 8), loaf), lane);
        for (var missing : lane)
            assertFalse(PackedRation.clear(FEET, loaf, at -> !at.equals(missing)));
    }

    @Test void aDiagonalDoesNotCutACornerAndLongRoutesDoNotSpendASurvey() {
        var diagonal = new Cell(38, 7);
        assertTrue(PackedRation.clear(FEET, diagonal, at -> true));
        assertFalse(PackedRation.clear(FEET, diagonal, at -> !at.equals(new Cell(39, 8))));
        assertFalse(PackedRation.clear(FEET, diagonal, at -> !at.equals(new Cell(40, 7))));
        assertFalse(PackedRation.clear(FEET, new Cell(45, 8), at -> fail("Too far")));
    }
}
