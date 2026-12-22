package dev.olympus.server;

import dev.olympus.server.LoadedReturn.Evidence;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoadedReturnTest {
    @Test void longBranchesUseLocalStairsBeforeScoutingForMoreWood() {
        int span = 27 * 27 + 214 * 214;
        assertTrue(Evidence.needsLocalExit(147, span, true));
        assertTrue(Evidence.needsLocalExit(162, 10, true));
        assertFalse(Evidence.needsLocalExit(147, span, false));
        assertFalse(Evidence.needsLocalExit(147, 10, true));
        assertFalse(Evidence.needsLocalExit(0, span, true));
    }

    @Test void aRestartedHaulCanHeadHomeFromAnOutlyingMountainShaft() {
        int horizontal = 130 * 130 + 42 * 42;
        assertTrue(horizontal > 128 * 128);
        assertTrue(Evidence.inHaulRange(-36, horizontal));
        assertTrue(Evidence.inHaulRange(160, 192 * 192));
        assertFalse(Evidence.inHaulRange(161, horizontal));
        assertFalse(Evidence.inHaulRange(-161, horizontal));
        assertFalse(Evidence.inHaulRange(0, 193 * 193));
    }

    @Test void aMinerCanEndADeepShiftWithRoomLeftInTheBag() {
        assertTrue(Evidence.endShift(117, 20, 1, 0));
        assertTrue(Evidence.endShift(117, 2, 0, 64));
        assertFalse(Evidence.endShift(117, 20, 0, 64));
        assertFalse(Evidence.endShift(117, 2, 0, 0));
        assertFalse(Evidence.endShift(3, 2, 1, 64));
    }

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
        assertTrue(new Evidence(32, 512, 5, true, true).stranded(2, 0));
    }

    @Test void openRimNeedsTwoFailedWalksAndAMiningLoadButNoFixedMixOfStone() {
        var load = new Evidence(710, 14, 7, false, true);
        assertTrue(load.atRim(2, 9));
        assertFalse(load.stranded(2, 9));
        assertFalse(load.atRim(1, 9));
        assertFalse(load.atRim(2, 65));
        assertFalse(new Evidence(120, 7, 1, true, true).atRim(2, 0));
        assertFalse(new Evidence(200, 0, 0, true, true).atRim(2, 0));
        assertFalse(new Evidence(200, 0, 1, true, false).atRim(2, 0));
    }

    @Test void noTunnelForAnOrdinaryHaulAnUnpreparedMinerOrAnOpenPack() {
        assertFalse(new Evidence(63, 64, 1, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 63, 1, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 0, true, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 1, false, true).stranded(2, 0));
        assertFalse(new Evidence(64, 64, 1, true, false).stranded(2, 0));
    }
}
