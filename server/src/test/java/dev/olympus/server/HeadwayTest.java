package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HeadwayTest {
    private static final int STEP = 20;

    /** Walks from one place to the other at four blocks in twenty ticks and asks on the way. Returns whether the place was given up. */
    private static boolean walk(Headway way, int goalX, int goalZ, int fromX, int fromZ, int toX, int toZ) {
        int steps = (int) Math.ceil(Math.hypot(toX - fromX, toZ - fromZ) / 4);
        boolean stuck = false;
        for (int i = 1; i <= steps; i++) {
            var feet = new BlockPos(fromX + (toX - fromX) * i / steps, 64, fromZ + (toZ - fromZ) * i / steps);
            stuck |= way.stuck(goalX, goalZ, Math.hypot(goalX - feet.getX(), goalZ - feet.getZ()), feet, STEP);
        }
        return stuck;
    }

    @Test void theWayRoundALongRavineIsHeadway() {
        var way = new Headway();
        assertFalse(walk(way, 60, 0, 0, 0, 15, 0));
        // To one end of it in vain, back over known ground, and round the other end.
        assertFalse(walk(way, 60, 0, 15, 0, 15, -50));
        assertFalse(walk(way, 60, 0, 15, -50, 15, 0));
        assertFalse(walk(way, 60, 0, 15, 0, 15, 60));
        assertFalse(walk(way, 60, 0, 15, 60, 60, 0));
    }

    @Test void toAndFroInFrontOfACliffIsNot() {
        var way = new Headway();
        assertFalse(walk(way, 98, 0, 0, 0, 0, 25));
        boolean stuck = false;
        for (int i = 0; i < 5 && !stuck; i++) stuck = walk(way, 98, 0, 0, 25, 0, 0) | walk(way, 98, 0, 0, 0, 0, 25);
        assertTrue(stuck);
    }

    @Test void newGroundFarAwayFromThePlaceDoesNotCount() {
        var way = new Headway();
        assertFalse(walk(way, 40, 0, 0, 0, -32, 0));
        assertTrue(walk(way, 40, 0, -32, 0, -232, 0));
    }

    @Test void theNextTreeOfTheSameWoodGetsNoNewTime() {
        var way = new Headway();
        var feet = new BlockPos(0, 64, 0);
        for (int i = 0; i < Headway.PATIENCE / STEP; i++) assertFalse(way.stuck(50, 0, 50, feet, STEP));
        assertTrue(way.stuck(50, 0, 50, feet, STEP));
        assertTrue(way.stuck(55, 6, 55, feet, STEP), "its neighbour");
        assertFalse(way.stuck(0, 80, 80, feet, STEP), "another place");
    }

    @Test void onlyTheTimeSinceTheLastStepNearerIsLost() {
        var way = new Headway();
        walk(way, 98, 0, 0, 0, 80, 0);
        assertEquals(0, way.lost());
        walk(way, 98, 0, 80, 0, 80, 40);
        assertEquals(200, way.lost());
        way.stuck(0, 80, 80, new BlockPos(80, 64, 40), STEP);
        assertEquals(0, way.lost(), "another place");
    }

    @Test void theNoteOfTheGroundIsBounded() {
        var way = new Headway();
        int calls = 0;
        // Always new ground, never nearer: it ends all the same.
        while (!way.stuck(0, 0, 100, new BlockPos(calls * 8, 64, 0), STEP)) assertTrue(++calls < 200);
        assertEquals(64 + Headway.PATIENCE / STEP - 1, calls);
    }
}
