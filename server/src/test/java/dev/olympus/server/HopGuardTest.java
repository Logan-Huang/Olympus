package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static dev.olympus.server.HopGuard.LIMIT;
import static dev.olympus.server.HopGuard.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

class HopGuardTest {
    private static final Cell EAST = new Cell(1, 0);
    private static final Cell NORTH = new Cell(0, -1);
    private final UUID worker = UUID.randomUUID();

    @Test void collectingASaplingDoesNotRetryTheSameFailedJump() {
        var guard = new HopGuard();
        assertEquals(LAST, guard.takeoff(worker, 26.3, 64, 65.5, EAST, 6714, true, 1));
        assertEquals(BLOCKED, guard.takeoff(worker, 26.4, 64, 65.55, EAST, 6727, true, 1));
        assertEquals(LAST, guard.takeoff(worker, 27.3, 64, 65.55, EAST, 6740, true, 1));
        assertEquals(JUMP, guard.takeoff(worker, 27.3, 64, 65.5, EAST, 6753, true, LIMIT));
    }

    @Test void repeatedTakeoffsFromOneSpotAreReportedStuck() {
        var guard = new HopGuard();
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 100, true, LIMIT));
        // Airborne ticks of the same jump never count.
        for (int t = 101; t < 112; t++) assertEquals(WAIT, guard.takeoff(worker, 0.5, 65, 0.5, EAST, t, false, LIMIT));
        assertEquals(JUMP, guard.takeoff(worker, 0.6, 64, 0.4, EAST, 112, true, LIMIT));
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 124, true, LIMIT));
        assertEquals(LAST, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 136, true, LIMIT));
        assertEquals(BLOCKED, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 148, true, LIMIT));
        // A fresh navigator for the same player does not reset the count.
        assertEquals(BLOCKED, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 300, true, LIMIT));
    }

    @Test void progressOrAPauseClearsTheCount() {
        var guard = new HopGuard();
        for (int i = 0; i < 3; i++) guard.takeoff(worker, 0.5, 64, 0.5, EAST, 100 + 12 * i, true, LIMIT);
        // A staircase moves the takeoff a block each time.
        assertEquals(JUMP, guard.takeoff(worker, 1.5, 64, 0.5, EAST, 140, true, LIMIT));
        for (int i = 0; i < 3; i++) guard.takeoff(worker, 1.5, 64, 0.5, EAST, 152 + 12 * i, true, LIMIT);
        assertEquals(BLOCKED, guard.takeoff(worker, 1.5, 64, 0.5, EAST, 200, true, LIMIT));
        assertEquals(JUMP, guard.takeoff(worker, 1.5, 64, 0.5, EAST, 188 + HopGuard.WINDOW + 1, true, LIMIT));
        // Each player has their own count.
        assertEquals(JUMP, guard.takeoff(UUID.randomUUID(), 1.5, 64, 0.5, EAST, 200, true, LIMIT));
    }

    @Test void retriesFromAnotherSideAfterLandingBackOnTheSameFloorTwice() {
        var guard = new HopGuard();
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 100, true, LIMIT));
        assertEquals(WAIT, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 101, true, LIMIT));
        assertNull(guard.missed(worker, 0.5, 64, 0.5, 112));
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 112, true, LIMIT));
        assertEquals(EAST, guard.missed(worker, 0.59, 64, 0.5, 124));
        assertNull(guard.missed(UUID.randomUUID(), 0.5, 64, 0.5, 124));
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 64, 0.5, NORTH, 124, true, LIMIT));
        assertNull(guard.missed(worker, 0.5, 64, 0.5, 136));
        assertEquals(LAST, guard.takeoff(worker, 0.5, 64, 0.5, EAST, 136, true, LIMIT));
        assertEquals(BLOCKED, guard.takeoff(worker, 0.5, 64, 0.5, NORTH, 148, true, LIMIT));
    }

    @Test void landingOnAnUpperTreadClearsMissesEvenNearTheTakeoffPoint() {
        var guard = new HopGuard();
        for (int i = 0; i < 2; i++)
            guard.takeoff(worker, 0.7, 64, 0.5, EAST, 100 + 12 * i, true, LIMIT);
        assertEquals(EAST, guard.missed(worker, 0.7, 64, 0.5, 124));
        assertNull(guard.missed(worker, 1.2, 65, 0.5, 136));
        assertNull(guard.missed(worker, 0.7, 64, 0.5, 148));
        assertEquals(LAST, guard.takeoff(worker, 0.7, 64, 0.5, EAST, 148, true, 1));
    }
}
