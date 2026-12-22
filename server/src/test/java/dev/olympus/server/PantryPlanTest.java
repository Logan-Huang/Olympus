package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class PantryPlanTest {
    @Test void mealBreakLeavesCriticalRecoveryAloneAndExpiresEvenWithoutFood() {
        assertFalse(MealPolicy.wounded(6));
        assertTrue(MealPolicy.wounded(6.23f));
        assertTrue(MealPolicy.wounded(7.87f));
        assertFalse(MealPolicy.wounded(10));
        var stop = new MealPolicy.Break(250, false);
        assertTrue(stop.active(250));
        assertTrue(stop.active(609));
        assertFalse(stop.active(610));
        assertFalse(stop.retry(2649));
        assertTrue(stop.retry(2650));
        assertFalse(stop.renew(650, 17));
        assertTrue(stop.renew(650, 18));
        assertFalse(new MealPolicy.Break(650, true).renew(1100, 18));
    }

    @Test void onlyEquippedMinersTakeLongTripRations() {
        assertEquals(2, MealPolicy.reserve(false, true));
        assertEquals(2, MealPolicy.reserve(true, false));
        assertEquals(6, MealPolicy.reserve(true, true));
        assertTrue(MealPolicy.READY.containsAll(MealPolicy.RATIONS));
        assertFalse(MealPolicy.RATIONS.contains("rotten_flesh"));
        assertFalse(MealPolicy.RATIONS.contains("chicken"));
        assertFalse(MealPolicy.RATIONS.contains("sweet_berries"));
        assertTrue(MealPolicy.RATIONS.stream().allMatch(TransferPlan::allowed));
        assertTrue(TransferPlan.allowed("wheat_seeds"));
        assertFalse(TransferPlan.allowed("reserved:minecraft:bread"));
    }

    @Test void poolSmallFindsOnlyAfterAnEmptySearchAndKeepReplantingStock() {
        assertEquals(0, MealPolicy.seedGift(3, false, false));
        assertEquals(3, MealPolicy.seedGift(3, false, true));
        assertEquals(0, MealPolicy.seedGift(4, false, true));
        assertEquals(0, MealPolicy.seedGift(7, false, true));
        assertEquals(0, MealPolicy.seedGift(2, true, false));
        assertEquals(5, MealPolicy.seedGift(7, true, false));
    }

    @Test void exactPantryTripIgnoresOtherBoxesAndUncreditedItems() {
        var at = new StorageLedger.Location("minecraft:overworld", 1, 62, 2);
        var far = new StorageLedger.Location("minecraft:overworld", 100, 62, 200);
        var need = new StockRun.Need(0, 0, Map.of("bread", 6), at);
        var all = Map.of("bread", 10);
        assertNull(need.match(new StorageLedger.Entry(far,"chest",1,3,5,true,all,all,Map.of())));
        assertNull(need.match(new StorageLedger.Entry(at,"chest",1,3,5,true,all,Map.of(),Map.of())));
        assertEquals(new HomeChest.Gift("bread", 3), need.match(new StorageLedger.Entry(
                at,"chest",1,3,5,true,all,Map.of("bread",3),Map.of())));
    }
}
