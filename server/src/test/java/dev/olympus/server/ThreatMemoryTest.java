package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class ThreatMemoryTest {
    @Test void onlyMeaningfulApproachIntoMeleeRangeCountsAsClosing() {
        assertTrue(ThreatMemory.closing(4, -3, 3.8, -3, 1, -3));
        assertFalse(ThreatMemory.closing(5, -3, 4, -3, 1, -3));
        assertFalse(ThreatMemory.closing(2, 0, 2.3, 0, 0, 0));
        assertFalse(ThreatMemory.closing(2, 0, 1.98, 0, 0, 0));
        assertFalse(ThreatMemory.closing(2, 0, 0, 2, 0, 0));
    }

    @Test void alertExpiresEvenIfTheThreatWasOnceClose() {
        var memory = new ThreatMemory();
        assertNull(memory.escape(0, 0, 0, 20));
        memory.observe(20, 3, 0);
        assertEquals(new ThreatMemory.Escape(-4, 0), memory.escape(39, 0, 0, 20));
        assertNull(memory.escape(40, 0, 0, 20));
    }

    @Test void injuredSurvivorsRetreatFartherAndReassessAfterSafety() {
        var memory = new ThreatMemory();
        memory.observe(1, 0, 0);
        assertEquals(new ThreatMemory.Escape(0, 11), memory.escape(2, 0, 8, 6));
        assertNull(memory.escape(3, 0, 8, 20));
        assertNull(memory.escape(4, 0, 4, 6));
    }

    @Test void aThrowerIsLeftFartherBehindThanAFist() {
        var memory = new ThreatMemory();
        memory.observe(1, 0, 0, 22);
        assertEquals(new ThreatMemory.Escape(0, 22), memory.escape(2, 0, 12, 20));
        assertNull(memory.escape(3, 0, 21.5, 20));
        memory.observe(4, 0, 0);
        assertNull(memory.escape(5, 0, 12, 20));
    }

    @Test void newObservationChangesTheRouteAndOverlapHasAFiniteFallback() {
        var memory = new ThreatMemory();
        memory.observe(1, 0, 0);
        assertEquals(new ThreatMemory.Escape(7, 0), memory.escape(1, 0, 0, 20));
        memory.observe(2, 2, 2);
        var route = memory.escape(3, 0, 0, 20);
        assertTrue(route.x() < 0 && route.z() < 0);
        assertEquals(7, Math.hypot(route.x() - 2, route.z() - 2), 0.0001);
    }

    @Test void onlyARunnerWithoutAShieldIgnoresTheArrow() {
        assertTrue(ThreatMemory.outrunning(0.118, false));
        assertFalse(ThreatMemory.outrunning(0.118, true));
        assertFalse(ThreatMemory.outrunning(0, false));
    }

    @Test
    void aRunnerDoesNotTurnForEveryPursuer() {
        // The first steps are slow and may cost one more blow.
        assertTrue(ThreatMemory.underWay(0, 0, true));
        assertTrue(ThreatMemory.underWay(15, 0.2, true));
        assertTrue(ThreatMemory.underWay(60, 0.2, false));
        // Blocked, or chased by something faster.
        assertFalse(ThreatMemory.underWay(9, 0.01, false));
        assertFalse(ThreatMemory.underWay(30, 0.2, true));
    }
}
