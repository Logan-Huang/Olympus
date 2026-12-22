package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static dev.olympus.server.HopGuard.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

class HopGuardTest {
    private final UUID worker = UUID.randomUUID();

    @Test void collectingASaplingDoesNotRetryTheSameFailedJump() {
        var guard = new HopGuard();
        assertEquals(LAST, guard.takeoff(worker, 26.3, 65.5, 6714, true, 1));
        assertEquals(BLOCKED, guard.takeoff(worker, 26.4, 65.55, 6727, true, 1));
        assertEquals(LAST, guard.takeoff(worker, 27.3, 65.55, 6740, true, 1));
        assertEquals(JUMP, guard.takeoff(worker, 27.3, 65.5, 6753, true));
    }

    @Test void repeatedTakeoffsFromOneSpotAreReportedStuck() {
        var guard = new HopGuard();
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 0.5, 100, true));
        // Airborne ticks of the same jump never count.
        for (int t = 101; t < 112; t++) assertEquals(JUMP, guard.takeoff(worker, 0.5, 0.5, t, false));
        assertEquals(JUMP, guard.takeoff(worker, 0.6, 0.4, 112, true));
        assertEquals(JUMP, guard.takeoff(worker, 0.5, 0.5, 124, true));
        assertEquals(LAST, guard.takeoff(worker, 0.5, 0.5, 136, true));
        assertEquals(BLOCKED, guard.takeoff(worker, 0.5, 0.5, 148, true));
        // A fresh navigator for the same player does not reset the count.
        assertEquals(BLOCKED, guard.takeoff(worker, 0.5, 0.5, 300, true));
    }

    @Test void progressOrAPauseClearsTheCount() {
        var guard = new HopGuard();
        for (int i = 0; i < 3; i++) guard.takeoff(worker, 0.5, 0.5, 100 + 12 * i, true);
        // A staircase moves the takeoff a block each time.
        assertEquals(JUMP, guard.takeoff(worker, 1.5, 0.5, 140, true));
        for (int i = 0; i < 3; i++) guard.takeoff(worker, 1.5, 0.5, 152 + 12 * i, true);
        assertEquals(BLOCKED, guard.takeoff(worker, 1.5, 0.5, 200, true));
        assertEquals(JUMP, guard.takeoff(worker, 1.5, 0.5, 188 + HopGuard.WINDOW + 1, true));
        // Each player has their own count.
        assertEquals(JUMP, guard.takeoff(UUID.randomUUID(), 1.5, 0.5, 200, true));
    }
}
