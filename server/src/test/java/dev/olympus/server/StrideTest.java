package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrideTest {
    @Test void aSteadySprintMatchesTheVanillaTopSpeed() {
        // About 5.6 blocks a second: 0.286 a tick moved, 0.156 carried between ground ticks.
        double carried = Stride.steadySprint();
        assertEquals(0.156, carried, 0.001);
        assertEquals(0.286, carried / Stride.GROUND_KEEP, 0.001);
    }

    @Test void aJumpFromLevelGroundTakesTwelveTicksAndRisesAboutABlockAndAQuarter() {
        var hop = Stride.sprintJump(Stride.steadySprint());
        assertEquals(Stride.AIRTIME, hop.ticks());
        assertEquals(1.252, hop.peak(), 0.001);
        // The boost is mostly spent by ground friction on the takeoff tick: one jump gains a quarter block.
        assertEquals(3.68, hop.length(), 0.01);
        assertTrue(hop.length() > Stride.AIRTIME * Stride.steadySprint() / Stride.GROUND_KEEP);
    }

    @Test void chainedJumpsCarryAirSpeedIntoTheNextTakeoff() {
        var first = Stride.sprintJump(Stride.steadySprint());
        var second = Stride.sprintJump(first.landing());
        assertEquals(0.264, first.landing(), 0.001);
        // About seven blocks a second once chained, a quarter faster than sprinting.
        assertEquals(4.21, second.length(), 0.02);
        assertTrue(second.length() / Stride.AIRTIME > 1.2 * Stride.steadySprint() / Stride.GROUND_KEEP);
    }

    @Test void fullInputBoundsAWeakerJump() {
        double carried = Stride.steadySprint();
        var full = Stride.sprintJump(carried);
        var eased = Stride.sprintJump(carried, Stride.SPRINT_ACCEL * 0.98, Stride.AIR_SPRINT_ACCEL * 0.98);
        var standing = Stride.sprintJump(0);
        assertTrue(eased.length() < full.length());
        assertTrue(standing.length() < full.length());
        assertEquals(full.ticks(), standing.ticks());
    }

    @Test void rejectsBackwardOrUnknownMotion() {
        assertThrows(IllegalArgumentException.class, () -> Stride.sprintJump(-0.1));
        assertThrows(IllegalArgumentException.class, () -> Stride.sprintJump(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Stride.sprintJump(0.1, Double.POSITIVE_INFINITY, 0.02));
    }

    @Test void knowsWhoWillBeInTheWay() {
        // Two who run at each other in one lane, twelve blocks apart.
        assertFalse(Stride.meet(12, 0, -0.57, 0, 19, 1));
        assertTrue(Stride.meet(11, 0, -0.57, 0, 20, 1));
        assertFalse(Stride.meet(11, 1.2, -0.57, 0, 20, 1), "passes beside");
        assertFalse(Stride.meet(4, 0, 0, 0, 20, 1), "as fast as I am");
        assertFalse(Stride.meet(3, 0, 0.1, 0, 20, 1), "runs away");
        assertTrue(Stride.meet(0.5, 0, 0.1, 0, 20, 1), "stands here already");
    }
}
