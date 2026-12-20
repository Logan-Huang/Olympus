package dev.olympus.server;

import dev.olympus.server.LoadedReturn.Evidence;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoadedReturnTest {
    @Test void depthDoesNotSpendTheHorizontalReturnBudget() {
        int horizontalSquared = 79 * 79 + 67 * 67;
        assertTrue(horizontalSquared + 90 * 90 > 128 * 128);
        assertTrue(Evidence.inStairRange(90, horizontalSquared, 128));
        assertFalse(Evidence.inStairRange(90, horizontalSquared, 96));
        assertTrue(Evidence.inStairRange(160, 128 * 128, 128));
        assertFalse(Evidence.inStairRange(12, 129 * 129, 128));
        assertFalse(Evidence.inStairRange(161, 0, 128));
        assertFalse(Evidence.inStairRange(9, 0, 128));
    }

    @Test void onlyAnAscendingCoveredRouteCanContinueBeyondSixtyFourSteps() {
        assertTrue(Evidence.stepBudget(63, 16, 16, Integer.MIN_VALUE));
        assertTrue(Evidence.stepBudget(64, 16, 78, 78));
        assertTrue(Evidence.stepBudget(84, 16, 98, 95));
        assertFalse(Evidence.stepBudget(84, 16, 99, 95));
        assertFalse(Evidence.stepBudget(70, 16, 50, 50));
        assertFalse(Evidence.stepBudget(65, 16, 79, Integer.MIN_VALUE));
        assertFalse(Evidence.stepBudget(160, -60, 99, 99));
    }

    @Test void proximityToTheDoorDoesNotEndAClimbUnderneathIt() {
        assertTrue(Evidence.below(57, 94));
        assertTrue(Evidence.below(80, 94));
        assertTrue(Evidence.below(81, 94));
        assertTrue(Evidence.below(91, 94));
        assertFalse(Evidence.below(92, 94));
        assertFalse(Evidence.below(94, 94));
        assertFalse(Evidence.below(107, 94));
    }

    @Test void climbsAboveTheVillageUntilClearOfTheLastWitnessedRoof() {
        assertTrue(Evidence.followStairs(84, 94, 27, 84));
        assertTrue(Evidence.followStairs(94, 94, 37, 94));
        assertTrue(Evidence.followStairs(98, 94, 41, 95));
        assertFalse(Evidence.followStairs(99, 94, 42, 95));
        assertFalse(Evidence.followStairs(96, 94, 0, 96));
        assertFalse(Evidence.followStairs(94, 94, 1, Integer.MIN_VALUE));
    }

    @Test void onlyRepeatedObstructionsInOneChamberQualify() {
        var load = new Evidence(521, 218, 2, true, true);
        assertFalse(load.stranded(0, 0));
        assertFalse(load.stranded(1, 0));
        assertFalse(load.stranded(2, 65));
        assertTrue(load.stranded(2, 16));
    }

    @Test void noTunnelForAnOrdinaryHaulAnUnpreparedMinerOrAnOpenPack() {
        assertFalse(new Evidence(63, 64, 1, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 63, 1, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 0, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 1, false, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 1, true, false).stranded(2, 0));
    }
}
