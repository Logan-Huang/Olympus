package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MiningReserveTest {
    @Test void aWholeSuitOnlyOnAHealthyDeepShiftWithEnoughSpareCuts() {
        var deep = new MiningReserve(80, 208, 208, 0, 6, 0, false);
        assertEquals(24, deep.bankAt(true, 16, 15));
        assertEquals(12, deep.bankAt(false, 20, 20));
        assertEquals(16, deep.bankAt(true, 15, 20));
        assertEquals(16, deep.bankAt(true, 20, 14));
        assertEquals(16, new MiningReserve(80, 207, 207, 0, 6, 0, false).bankAt(true, 20, 20));
        assertEquals(16, new MiningReserve(80, 208, 208, 0, 5, 0, false).bankAt(true, 20, 20));
    }

    @Test void minerStaysAtDepthWithStoneAndAnOrePickUntilActualReturnReserve() {
        var deep = new MiningReserve(64, 91, 75, 16, 4, 11, true);
        assertTrue(deep.protectPick());
        assertTrue(deep.canWorkBranch());
        assertFalse(new MiningReserve(64, 68, 52, 16, 4, 11, true).canWorkBranch());
        assertFalse(new MiningReserve(64, 180, 4, 131, 4, 11, true).canWorkBranch());
        var spentStone = new MiningReserve(64, 75, 75, 0, 4, 11, true);
        assertFalse(spentStone.canWorkBranch());
        assertTrue(spentStone.needsRockPick());
    }
    @Test void costFollowsTheKnownRouteAndBridgeWork() {
        assertEquals(15, MiningReserve.returnCuts(65, 12, 0));
        assertEquals(18, MiningReserve.returnCuts(65, 13, 0));
        assertEquals(22, MiningReserve.returnCuts(65, 13, 2));
        assertEquals(42, MiningReserve.returnCuts(65, 120, 0));
        assertEquals(42 + 78 * 3, MiningReserve.returnCuts(-14, 120, 0));
    }

    @Test void oneShortSurveyThenBudgetForTheMissingStairs() {
        assertEquals(15 + 24 * 3, MiningReserve.returnCuts(-53, 8, 0));
        assertEquals(15 + 117 * 3, MiningReserve.returnCuts(-53, 9, 0));
        assertEquals(15 + 120 * 3, MiningReserve.returnCuts(-64, 9, 0));
    }

    @Test void nobodyCutsStairsUpFromAnEntranceInTheOpen() {
        int low = MiningReserve.returnCuts(-60, 9, 0, 0, true);
        assertEquals(15, low);
        assertEquals(15 + 4, MiningReserve.returnCuts(-60, 9, 2, 0, true));
        assertEquals(15 + 120 * 3, MiningReserve.returnCuts(-60, 9, 0, 0, false));
        // The last uses of an iron pick, three stones, two sticks and four boards.
        assertTrue(new MiningReserve(low, 64, 64, 0, 4, 2, false).needsRockPick());
    }

    @Test void aCarriedWorkshopCanRenewToolsWithoutAbandoningTheNinthTread() {
        int artemis = MiningReserve.returnCuts(11, 9, 0, 1);
        assertEquals(63, artemis);
        assertTrue(new MiningReserve(artemis, 100, 94, 6, 25, 6, true).canWorkBranch());
        assertTrue(new MiningReserve(artemis, 94, 94, 0, 25, 6, true).needsRockPick());
        assertEquals(174, MiningReserve.returnCuts(11, 9, 0, 0));
        assertEquals(15 + 80 * 3, MiningReserve.returnCuts(-58, 9, 0, 1));
        assertEquals(15 + 48 + 4, MiningReserve.returnCuts(-58, 9, 2, 3));
        assertEquals(15 + 4, MiningReserve.returnCuts(100, 9, 2, 3));
    }

    @Test void makeTheBackupBeforeTheLastSurveyAndStopBeforeTheLastCuts() {
        var fresh = new MiningReserve(100, 133, 133, 0, 10, 4, true);
        assertFalse(fresh.protectPick());
        var fading = new MiningReserve(100, 132, 132, 0, 10, 4, true);
        assertTrue(fading.protectPick());
        assertFalse(fading.stopCutting());
        var low = new MiningReserve(100, 104, 100, 4, 10, 4, true);
        assertTrue(low.stopCutting());
    }

    @Test void preserveOreGradeToolsEvenWithPlentyOfWoodenWear() {
        assertTrue(new MiningReserve(42, 155, 96, 0, 0, 2, true).protectPick());
        assertFalse(new MiningReserve(42, 155, 96, 59, 0, 2, true).protectPick());
    }

    @Test void noCreditForAFixedTableOrUnmadeHandles() {
        var light = new MiningReserve(42, 155, 96, 59, 5, 0, false);
        assertEquals(6, light.replacementBoards());
        assertEquals(14, light.packingBoards());
        assertFalse(light.canSpend(0, 0));
        var packed = new MiningReserve(42, 155, 96, 59, 8, 4, true);
        assertEquals(0, packed.replacementBoards());
        assertEquals(8, packed.packingBoards());
        assertTrue(packed.canSpend(8, 2));
        assertFalse(packed.canSpend(8, 3));
        assertTrue(packed.canSpend(6, 3));
    }

    @Test void onlyFundOneWorkingStonePickWhenOreToolNeedsProtection() {
        assertTrue(new MiningReserve(42, 96, 96, 0, 2, 0, true).needsRockPick());
        assertFalse(new MiningReserve(42, 96, 96, 0, 1, 0, true).needsRockPick());
        assertFalse(new MiningReserve(42, 97, 96, 1, 2, 0, true).needsRockPick());
        assertFalse(new MiningReserve(42, 97, 97, 0, 2, 0, true).needsRockPick());
        assertFalse(new MiningReserve(42, 20, 0, 0, 6, 0, false).needsRockPick());
        assertFalse(new MiningReserve(300, 24, 24, 0, 6, 0, false).needsRockPick());
    }
}
