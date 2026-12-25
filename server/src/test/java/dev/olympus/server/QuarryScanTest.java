package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

final class QuarryScanTest {
    @Test void delayedCobbleCanMergeWithoutFailingOrCreditingExtraCuts() {
        var pickups = new Quarry.Pickups();
        assertTrue(pickups.observe(0));
        for (int i = 1; i <= 6; i++) assertTrue(pickups.collect(i));
        assertTrue(pickups.collect(8));
        assertEquals(7, pickups.cuts());
        assertTrue(pickups.observe(8));
        assertFalse(pickups.collect(8));
        assertFalse(pickups.observe(7));
        assertTrue(pickups.observe(9));
        assertFalse(pickups.collect(9));
        assertTrue(pickups.collect(10));
        assertEquals(8, pickups.cuts());
    }

    @Test void aWoodenPickaxeBringsAPartOfALargeOrder() {
        int uses = 59, room = 64 * 30;
        assertEquals(0, Quarry.take(64, uses, room, false), "all or nothing");
        assertEquals(59, Quarry.take(64, uses, room, true));
        // Every stone takes one off both numbers, so an order that began short stayed short to the end.
        for (int cut = 0; cut < 59; cut++) assertEquals(0, Quarry.take(64 - cut, uses - cut, room, false));
        assertEquals(0, Quarry.take(5, 0, room, true), "the pickaxe is gone");
        assertEquals(0, Quarry.take(5, 59, 0, true), "the pack is full");
        assertEquals(12, Quarry.take(64, uses, 12, true));
        assertEquals(8, Quarry.take(8, uses, room, false));
        assertEquals(8, Quarry.take(8, uses, room, true));
    }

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
