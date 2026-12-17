package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

final class QuarryScanTest {
    @Test void scansBoundedHorizontalDiskNearestFirstAndSkipsOwnCell() {
        var scan = new QuarryScan();
        var seen = new HashSet<QuarryScan.Offset>();
        int distance = 0;
        int ticks = 0;
        while (!scan.exhausted()) {
            ticks++;
            for (int i = 0; i < QuarryScan.PER_TICK && !scan.exhausted(); i++) {
                var offset = scan.next();
                assertTrue(seen.add(offset));
                assertTrue(offset.distanceSquared() >= distance);
                distance = offset.distanceSquared();
                assertTrue(distance > 0 && distance <= QuarryScan.RADIUS * QuarryScan.RADIUS);
            }
        }
        assertEquals(440, seen.size());
        assertEquals(22, ticks);
    }

    @Test void coversTheFullEightBlockLedgeAndCanStartAgainAfterMoving() {
        var first = new QuarryScan();
        var second = new QuarryScan();
        int ledge = 0;
        while (!first.exhausted()) {
            var offset = first.next();
            assertEquals(offset, second.next());
            if (offset.z() == 4 && offset.x() >= -4 && offset.x() < 4) ledge++;
        }
        assertEquals(8, ledge);
    }
}
