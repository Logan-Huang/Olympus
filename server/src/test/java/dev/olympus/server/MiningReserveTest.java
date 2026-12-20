package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MiningReserveTest {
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
}
