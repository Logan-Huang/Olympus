package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StairQueueTest {
    private static final UUID MATE = new UUID(0, 1), OTHER = new UUID(0, 2);
    private static final BlockPos TREAD = new BlockPos(132, 29, 108);

    @Test void whoEatsOrMendsATreadIsWaitedFor() {
        var queue = new StairQueue();
        for (int now = 500; now < 500 + StairQueue.PATIENCE; now++) assertTrue(queue.waits(MATE, TREAD, now));
        assertFalse(queue.waits(MATE, TREAD, 500 + StairQueue.PATIENCE));
        // The next decision, 20 ticks later, does not begin again with somebody who has not moved since.
        assertFalse(queue.waits(MATE, TREAD, 520 + StairQueue.PATIENCE));
    }

    @Test void whoGoesOnATreadAtATimeIsWaitedForAllTheWay() {
        var queue = new StairQueue();
        for (int now = 0; now < 900; now++) assertTrue(queue.waits(MATE, TREAD.above(now / 90), now));
    }

    @Test void somebodyElseOrAnotherTimeBeginsAnew() {
        var queue = new StairQueue();
        queue.waits(MATE, TREAD, 0);
        assertTrue(queue.waits(OTHER, TREAD, 30));
        assertTrue(queue.waits(OTHER, TREAD, 60));
        assertTrue(queue.waits(OTHER, TREAD, 5_000));
        assertTrue(queue.waits(OTHER, TREAD, 5_040));
    }

    @Test void onOneTreadTheOneInFrontGoesFirst() {
        var next = new BlockPos(0, 11, 1);
        var back = new Vec3(0.5, 10, 0.3);
        var front = new Vec3(0.5, 10, 0.7);
        assertTrue(StairQueue.first(front, back, next));
        assertFalse(StairQueue.first(back, front, next));
        // Somebody on the next tread is not beside us.
        assertFalse(StairQueue.first(front, new Vec3(0.5, 11, 1.5), next));
    }
}
