package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WayHomeTest {
    private static final BlockPos HOME = new BlockPos(0, 64, 0);

    /** Footfalls every sixteen blocks from corner to corner. */
    private static List<BlockPos> walked(int... corners) {
        var steps = new ArrayList<>(List.of(HOME));
        for (int i = 0; i < corners.length; i += 2) {
            var from = steps.getLast();
            var to = new BlockPos(corners[i], 64, corners[i + 1]);
            int parts = Math.max(1, (int) Math.sqrt(from.distSqr(to)) / 16);
            for (int k = 1; k <= parts; k++) steps.add(from.offset((to.getX() - from.getX()) * k / parts, 0, (to.getZ() - from.getZ()) * k / parts));
        }
        return steps;
    }

    @Test void calledFromTheSouthToTheEastGoesStraightHome() {
        assertTrue(WayHome.round(walked(0, 130, 230, 0), new BlockPos(230, 64, 0)));
    }

    @Test void nobodyLeavesItsStepsForLess() {
        assertFalse(WayHome.round(walked(230, 0), new BlockPos(230, 64, 0)), "straight there");
        assertFalse(WayHome.round(walked(100, 60, 230, 0), new BlockPos(230, 64, 0)), "round a lake");
        assertFalse(WayHome.round(walked(0, 25, 30, 0), new BlockPos(30, 64, 0)), "half as far again, but near");
        assertFalse(WayHome.round(List.of(HOME), new BlockPos(400, 64, 0)), "no steps on record");
    }

    /** The steps on the straight way are added to the others. It stays the shorter one to the end, so nobody turns round for the longer. */
    @Test void itStaysSoUpToTheYard() {
        var steps = walked(0, 130, 230, 0);
        for (int x = 214; x > 30; x -= 16) {
            steps.add(new BlockPos(x, 64, 0));
            assertTrue(WayHome.round(steps, steps.getLast()), "at " + x);
        }
    }

    @Test void inStretchesAndTheLastOneEndsAtHome() {
        var feet = new BlockPos(230, 70, 0);
        int legs = 0;
        while (!feet.equals(HOME)) {
            var next = WayHome.leg(feet, HOME);
            assertTrue(Math.hypot(next.getX() - feet.getX(), next.getZ() - feet.getZ()) <= WayHome.STRETCH + 1);
            feet = next;
            assertTrue(++legs < 10);
        }
        assertEquals(5, legs);
    }

    /** The straight way ends at a gorge 80 blocks on. The whole way over the south is still there. */
    @Test void afterAFailedStretchAllOwnStepsAreLeft() {
        var steps = walked(0, 130, 230, 0);
        var known = List.copyOf(steps);
        var way = new WayHome();
        var feet = new BlockPos(230, 64, 0);
        for (int x = 230; x >= 150; x--) {
            feet = new BlockPos(x, 64, 0);
            // As the trip does it: a footfall whenever the last one is sixteen blocks off, and a look at the way after each stretch.
            if (steps.getLast().distSqr(feet) >= 16 * 16) steps.add(feet);
            if ((230 - x) % WayHome.STRETCH != 0) continue;
            WayHome.trim(steps, feet, true);
            assertTrue(way.straight(steps, feet));
        }
        assertTrue(way.strays(), "that was the straight way, so it takes no try off the other");
        assertFalse(way.strays(), "the next one does");
        assertFalse(way.straight());
        assertFalse(way.straight(steps, feet), "once on a trip");
        int stops = 0;
        for (; steps.size() > 1; stops++) {
            WayHome.trim(steps, feet, true);
            assertTrue(Math.sqrt(steps.getLast().distSqr(feet)) <= 34, "never far over ground that it has not walked: " + feet + " to " + steps.getLast());
            feet = steps.getLast();
            assertTrue(known.contains(feet) || feet.getZ() == 0);
        }
        assertEquals(HOME, steps.getLast());
        assertTrue(stops > 15, "all the way round: " + stops);
    }

    @Test void ownStepsAreCutShortAsBefore() {
        var steps = walked(200, 0);
        WayHome.trim(steps, new BlockPos(100, 64, 20), true);
        assertTrue(steps.getLast().getX() < 90 && steps.getLast().getX() > 70, "" + steps.getLast());
        var stuck = walked(200, 0);
        WayHome.trim(stuck, new BlockPos(100, 64, 20), false);
        assertEquals(new BlockPos(200, 64, 0), stuck.getLast());
        WayHome.trim(stuck, new BlockPos(200, 64, 3), false);
        assertTrue(stuck.getLast().getX() < 190);
    }
}
