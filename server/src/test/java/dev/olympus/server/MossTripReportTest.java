package dev.olympus.server;

import dev.olympus.server.MaterialTrip.Turn;
import dev.olympus.server.MossTripReport.End;
import dev.olympus.server.Skill.Outcome;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MossTripReportTest {
    @Test void unrelatedWorkSkipsEvenTheBaselineReads() {
        for (var item : new String[]{"spruce_log", "vine", "mossy_cobblestone", "flowering_azalea"})
            assertNull(MossTripReport.start(null, item, true, false));
        assertNull(MossTripReport.start(null, "moss_block", false, false));
        assertNull(MossTripReport.start(null, "moss_block", true, true));
    }

    @Test void aLongSearchDoesNotProveASightingOrExplainAnEmptyReturn() {
        var trip = new MossTripReport(14, 8);
        trip.turn(Turn.HUNGER, 552);
        trip.turn(Turn.BLOCKED_ROUTE, 2);
        trip.returned(End.HOME, 0);
        assertEquals("end=HOME recalled=false turn=HUNGER range=552 lead=none seen=false accessMisses=0"
                + " growth=none mined=0 picked=0 net=0", trip.finish(14, 8, false));
        assertNull(trip.finish(15, 9, false));
    }

    @Test void hintsAndDirectReportsAreNotLocalSightings() {
        var hint = new MossTripReport(0, 0);
        hint.report("azalea");
        assertTrue(hint.finish(0, 0, false).contains("lead=hint seen=false"));
        var direct = new MossTripReport(0, 0);
        direct.report("moss_carpet");
        direct.report("moss_block");
        direct.report("flowering_azalea_leaves");
        assertTrue(direct.finish(0, 0, false).contains("lead=direct seen=false"));
    }

    @Test void failedApproachesSurviveRetriesAndAreIndependentOfReturnFailure() {
        var trip = new MossTripReport(7, 2);
        trip.accessMiss();
        trip.accessMiss();
        trip.turn(Turn.FAILURES, 8);
        trip.returned(End.RETURN_BLOCKED, 0);
        assertEquals("end=RETURN_BLOCKED recalled=false turn=FAILURES range=8 lead=none seen=true accessMisses=2"
                + " growth=none mined=0 picked=0 net=0", trip.finish(7, 2, false));
    }

    @Test void fertilizingAndMiningDoNotProveAPickup() {
        var trip = new MossTripReport(9, 11);
        trip.sighted();
        trip.growth(Outcome.SUCCESS);
        trip.returned(End.HOME, 0);
        assertTrue(trip.finish(10, 11, false).endsWith("growth=SUCCESS mined=1 picked=0 net=0"));
    }

    @Test void anActualPickupCanBeStrandedOrLost() {
        var trip = new MossTripReport(9, 11);
        trip.sighted();
        trip.growth(Outcome.FAILED);
        trip.turn(Turn.PARTIAL, 40);
        trip.returned(End.RETURN_BLOCKED, 1);
        trip.returned(End.HOME, 2);
        String result = trip.finish(11, 13, false);
        assertTrue(result.startsWith("end=RETURN_BLOCKED "));
        assertTrue(result.endsWith("growth=FAILED mined=2 picked=2 net=1"));
    }

    @Test void interruptedWorkDoesNotInventAReturnOrReuseAnotherTripsCounters() {
        var stopped = new MossTripReport(0, 0);
        stopped.growth(Outcome.RUNNING);
        String result = stopped.finish(0, 0, false);
        assertTrue(result.startsWith("end=STOPPED recalled=false turn=none range=na "));
        assertTrue(result.endsWith("growth=RUNNING mined=0 picked=0 net=na"));
        assertNull(stopped.finish(0, 0, false));
        var next = new MossTripReport(0, 0);
        next.turn(Turn.RECALL, 3);
        next.returned(End.HOME, 1);
        assertEquals("end=HOME recalled=true turn=RECALL range=3 lead=none seen=false accessMisses=0"
                + " growth=none mined=0 picked=1 net=1", next.finish(0, 1, true));
    }
}
