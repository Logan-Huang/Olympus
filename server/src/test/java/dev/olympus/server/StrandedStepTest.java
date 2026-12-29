package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.olympus.server.RecoverySearch.Stranded.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

final class StrandedStepTest {
    private static final BlockPos START = new BlockPos(136, 95, 408), YARD = new BlockPos(136, 94, 141);

    private static RecoverySearch.Stranded packed() {
        var history = new RecoverySearch.Stranded();
        history.blocked(START, START, 103, 104);
        assertEquals(WAIT, history.afterSearch(414, 413, false, false));
        return history;
    }

    @Test void paidRoomAndEmptyRescanPermitOneEarlierAttemptAfterTheBlockedForage() {
        var history = packed();
        history.paidRoom(467);
        assertEquals(STEP, history.afterSearch(504, 503, false, true));
        history.blocked(START, START, 606, 607);
        assertEquals(WAIT, history.afterSearch(2000, 1999, true, true));
    }

    @Test void openSlotAloneOrPaymentWithoutThePackedMissStillNeedsBothLateChecks() {
        var open = new RecoverySearch.Stranded();
        open.blocked(START, START, 103, 104);
        open.paidRoom(467);
        for (var history : List.of(open, packed())) {
            assertEquals(WAIT, history.afterSearch(504, 503, false, true));
            assertEquals(WAIT, history.afterSearch(684, 683, true, true));
            assertEquals(RECHECK, history.afterSearch(1314, 1313, true, true));
            assertEquals(STEP, history.afterSearch(1404, 1403, true, true));
        }
    }

    @Test void noEarlyStepOnLostSpaceShortSeparationExpiredReceiptOrBrokenSearch() {
        var changed = packed();
        changed.paidRoom(467);
        assertEquals(WAIT, changed.afterSearch(504, 503, false, false));
        assertEquals(WAIT, changed.afterSearch(505, 504, false, true));
        for (int now : List.of(467, 503, 558)) {
            var history = packed();
            history.paidRoom(467);
            assertEquals(WAIT, history.afterSearch(now, now - 1, false, true));
        }
        for (var feet : List.of(START, START.north())) {
            var history = packed();
            history.paidRoom(467);
            history.observe(feet, !feet.equals(START));
            assertEquals(WAIT, history.afterSearch(504, 503, false, true));
        }
        var interrupted = packed();
        interrupted.paidRoom(467);
        assertEquals(WAIT, interrupted.afterSearch(504, 30, false, true));
        var renewed = packed();
        renewed.paidRoom(467);
        renewed.blocked(START, START, 479, 480);
        assertEquals(WAIT, renewed.afterSearch(504, 503, false, true));
    }

    @Test void actualBlockedSearchThenTwoLateEmptyDecisionsAllowOneAttempt() {
        var history = new RecoverySearch.Stranded();
        assertEquals(WAIT, history.empty(1400, 1400));
        history.blocked(START, START, 103, 104);
        assertEquals(WAIT, history.empty(1303, 1302));
        assertEquals(WAIT, history.empty(1304, 1199));
        assertEquals(RECHECK, history.empty(1314, 1313));
        assertEquals(WAIT, history.empty(1403, 1402));
        assertEquals(STEP, history.empty(1404, 1403));
        history.blocked(START, START, 1500, 1500);
        assertEquals(WAIT, history.empty(3000, 2999));
        assertEquals(WAIT, history.empty(5004, 5003));
        history.blocked(START, START, 5004, 5004);
        assertEquals(RECHECK, history.empty(6204, 6203));
    }

    @Test void aDistantFailureMovedLandingOrInterruptedSearchIsInsufficient() {
        var history = new RecoverySearch.Stranded();
        history.blocked(START, START, 100, 102);
        history.blocked(START, START.north(), 110, 111);
        assertEquals(WAIT, history.empty(1500, 1500));
        history.blocked(START, START, 1600, 1600);
        assertEquals(RECHECK, history.empty(2800, 2800));
        history.observe(START.north(), true);
        assertEquals(WAIT, history.empty(2900, 2900));
        history.blocked(START, START, 3000, 3000);
        history.observe(START, false);
        assertEquals(WAIT, history.empty(4500, 4500));
        history.blocked(START, START, 4600, 4600);
        assertEquals(WAIT, history.empty(8200, 8200));
    }

    @Test void renewedForageNeedsAnotherEmptyRecheckWithoutRestartingTheWholeWait() {
        var history = new RecoverySearch.Stranded();
        history.blocked(START, START, 100, 100);
        history.observe(START, true);
        assertEquals(RECHECK, history.empty(1300, 1300));
        history.blocked(START, START, 1390, 1390);
        assertEquals(RECHECK, history.empty(1480, 1480));
        assertEquals(STEP, history.empty(1570, 1570));
    }

    @Test void onlyTheFirstCardinalCellApproachingADistantSurfaceCrewCanBeTheGoal() {
        assertEquals(Direction.NORTH, RecoverySearch.YardStep.bearing(START, YARD));
        for (var side : Direction.Plane.HORIZONTAL) {
            var yard = START.relative(side, 260).relative(side.getClockWise(), 80);
            assertEquals(side, RecoverySearch.YardStep.bearing(START, yard));
            assertTrue(START.relative(side).distSqr(yard) < START.distSqr(yard));
        }
        assertNull(RecoverySearch.YardStep.bearing(START, null));
        assertNull(RecoverySearch.YardStep.bearing(START, START.east(255)));
        assertNull(RecoverySearch.YardStep.bearing(START, START.west(1024)));
        assertNull(RecoverySearch.YardStep.bearing(START, YARD.below(16)));
        assertNull(RecoverySearch.YardStep.bearing(START.atY(47), YARD.atY(47)));
    }

    @Test void eachTreadMustBeWitnessedIncludingBrakingRoomButOnlyOneStepIsAllowed() {
        var lane = List.of(START, START.north(), START.north(2));
        var seen = new ArrayList<BlockPos>();
        assertTrue(RecoverySearch.YardStep.clear(START, Direction.NORTH, seen::add));
        assertEquals(lane, seen);
        for (var unsafe : lane)
            assertFalse(RecoverySearch.YardStep.clear(START, Direction.NORTH, at -> !unsafe.equals(at)));
        var step = new RecoverySearch.YardStep(null, START, YARD, Direction.NORTH, 1404);
        assertEquals(START.north(), step.goal());
        assertTrue(step.inLane(START, 1404));
        assertTrue(step.inLane(START.north(), 1427));
        assertFalse(step.inLane(START.north(2), 1410));
        assertFalse(step.inLane(START.above(), 1410));
        assertFalse(step.inLane(START.west(), 1410));
        assertFalse(step.inLane(START, 1428));
    }
}
