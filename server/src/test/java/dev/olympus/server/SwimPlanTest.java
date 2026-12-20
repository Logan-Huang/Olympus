package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SwimPlanTest {
    @Test void aShallowDiveFitsOneBreathWithTheFloorInReserve() {
        assertTrue(SwimPlan.canDive(300, 6, 5));
        // Fifteen seconds of air does not cover twenty blocks out and back with the reserve kept.
        assertFalse(SwimPlan.canDive(300, 20, 18));
        assertFalse(SwimPlan.canDive(120, 6, 5));
    }

    @Test void turnsBackWhileTheRemainingAirStillCoversTheClimb() {
        int air = 300, depth = 8;
        // Spend air one tick at a time until the plan says to rise; the rise must then end above the floor.
        while (!SwimPlan.mustSurface(air, depth, 4)) air--;
        int rise = SwimPlan.toSurface(depth, 4);
        assertTrue(air - rise >= SwimPlan.SAFE_FLOOR, "air at the surface " + (air - rise));
        assertTrue(air > SwimPlan.SAFE_FLOOR);
    }

    @Test void refillsAtFourAirPerTick() {
        assertEquals(50, SwimPlan.refill(100, 300));
        assertEquals(0, SwimPlan.refill(300, 300));
        assertEquals(0, SwimPlan.refill(300, 400));
    }

    @Test void swimsOnlyWhenTheWayAroundIsLonger() {
        // A forty-block lake that runs thirty blocks to each side: around is about a hundred blocks.
        double detour = SwimPlan.detour(40, 30, 30);
        assertTrue(SwimPlan.preferSwim(40, detour));
        // A pond that ends four blocks to one side: walk around it.
        assertFalse(SwimPlan.preferSwim(10, SwimPlan.detour(10, 4, 30)));
        assertFalse(SwimPlan.preferSwim(80, 1000));
        assertFalse(SwimPlan.preferSwim(0, 100));
    }
}
