package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WorkReportTest {
    @Test void aFullMinerNamesTheObstacleInsteadOfClaimingToBeFree() {
        var goal = new Civilization.Goal("Unload mining supplies", List.of("Return to shared storage"), 0,
                "All 36 slots are full", "no progress toward destination");
        assertEquals("My pack is full. I couldn't get back to the house.",
                WorkReport.stopped(goal, "failed no progress toward destination"));
        assertTrue(WorkReport.stopped(goal.waiting(""), "idle").contains("shared chest"));
    }

    @Test void describeTheStepWithoutPromisingSuccess() {
        assertTrue(WorkReport.stopped(null, "failed checking the room walk timed out").contains("couldn't get in"));
        assertEquals("I reached -10, 94, 20.", WorkReport.stopped(null, "succeeded walking to -10, 94, 20"));
        assertTrue(WorkReport.stopped(null, "succeeded construction complete").contains("my part"));
        assertTrue(WorkReport.activity("gather 0/2 SCOUT").contains("looking"));
        assertTrue(WorkReport.activity("gather 2/3 BREAK").contains("cutting"));
        assertTrue(WorkReport.activity("gather 2/3 PICKUP").contains("collecting"));
        assertTrue(WorkReport.activity("stocking the house chest walking to -6, 94, 20").contains("chest"));
        assertNull(WorkReport.activity("survival RECOVER"));
    }
}
