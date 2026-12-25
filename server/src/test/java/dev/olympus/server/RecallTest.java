package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RecallTest {
    private static final UUID ATHENA = new UUID(0, 1);

    /** Out over flat ground, round the end of a ravine and on, with {@code dip} blocks down and up again on the way. */
    private static TrailWalk way(int dip) {
        var paths = new Footpaths();
        for (int z = 0; z <= 20; z++) paths.step(ATHENA, 0, 64, z);
        for (int x = 1; x <= 20; x++) paths.step(ATHENA, x, 64 - Math.min(dip, Math.min(x, 20 - x)), 20);
        for (int z = 19; z >= 0; z--) paths.step(ATHENA, 20, 64, z);
        return new TrailWalk(paths, new Vec3(0.5, 64, 0.5), paths.search(20.5, 64, 0.5, 0.5, 64, 0.5, 3));
    }

    private static TrailWalk find(Recall recall, int lowest) {
        for (int i = 0; i < 100; i++) {
            var found = recall.found(lowest);
            if (found != null) return found;
        }
        return null;
    }

    @Test void onlyAsksWhenTheWalkComesNoNearer() {
        var recall = new Recall();
        int tick = 0;
        // At a run nobody asks.
        for (double left = 60; left > 20; left -= 0.28) assertFalse(recall.asks(left, ++tick));
        // Along the edge of a ravine it does, and not at once.
        int from = tick;
        while (!recall.asks(20.5, ++tick)) assertTrue(tick - from <= Recall.ASTRAY + 5);
        assertTrue(tick - from >= Recall.ASTRAY - 5);
    }

    @Test void asksAFewTimesAndThenNoMore() {
        var recall = new Recall();
        int asked = 0;
        for (int tick = 1; tick < 5_000; tick++) if (recall.asks(20, tick)) {
            asked++;
            recall.begin(null, tick);
            assertNull(recall.found(Integer.MIN_VALUE));
        }
        assertEquals(3, asked);
    }

    @Test void findsTheWayTheCrewWent() {
        var recall = new Recall();
        var way = way(0);
        recall.asks(20, 1);
        recall.begin(way, 100);
        assertFalse(recall.asks(20, 200), "one search at a time");
        assertSame(way, find(recall, 61));
        assertNull(recall.found(61), "handed over once");
    }

    @Test void leavesAWayThatGoesDeeperThanTheWalkMay() {
        var recall = new Recall();
        recall.begin(way(5), 100);
        assertNull(find(recall, 61));
        recall.begin(way(3), 200);
        assertNotNull(find(recall, 61));
    }

    @Test void whoeverComesNearerAgainNeedsNone() {
        var recall = new Recall();
        recall.asks(20, 1);
        recall.begin(way(0), 60);
        recall.asks(18, 61);
        assertNull(find(recall, 61));
    }
}
