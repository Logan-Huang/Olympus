package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MealRecoveryTest {
    @Test void anOpenWoundThatCannotHealIsWorthAStop() {
        // Below 18 food nothing heals. Above it, or barely scratched, the work goes on.
        assertTrue(FieldMeal.needed(17, 13, 2, 0));
        assertTrue(FieldMeal.needed(17, 16, 1, 0));
        assertFalse(FieldMeal.needed(17, 17, 2, 0));
        assertFalse(FieldMeal.needed(18, 5, 2, 0));
        assertTrue(FieldMeal.needed(12, 20, 2, 0));
        assertFalse(FieldMeal.needed(12, 5, 0, 0), "nothing to cook");
        assertFalse(FieldMeal.needed(12, 5, 2, 1), "a meal is ready");
    }

    @Test void rawMeatWaitsForAMinuteBeforeItIsEatenForAWound() {
        assertTrue(MealPolicy.sore(17, 16));
        assertFalse(MealPolicy.sore(18, 14));
        assertFalse(MealPolicy.sore(17, 17));
        assertFalse(MealPolicy.endured(1199));
        assertTrue(MealPolicy.endured(1200));
    }

    @Test void aHealthyMinerCanUseAReserveBeforeStarving() {
        assertFalse(MealPolicy.stranded(3, 18, 599));
        assertTrue(MealPolicy.stranded(3, 18, 600));
        assertTrue(MealPolicy.stranded(6, 18, 600));
        assertFalse(MealPolicy.stranded(7, 18, 1200));
    }

    @Test void allowARescueWindowBeforeRiskingHungerAtSeventeen() {
        assertFalse(MealPolicy.stranded(17, 3, 599));
        assertTrue(MealPolicy.stranded(17, 3, 600));
        assertFalse(MealPolicy.stranded(18, 3, 600));
        assertFalse(MealPolicy.stranded(17, 7, 600));
    }

    @Test void repeatedFailedRoutesLeaveTimeForLocalForaging() {
        var first = MealPolicy.Miss.after(null, 40);
        assertFalse(first.ready(239));
        assertTrue(first.ready(240));
        var second = MealPolicy.Miss.after(first, 300);
        assertFalse(second.ready(699));
        assertTrue(second.ready(700));
        var third = MealPolicy.Miss.after(second, 720);
        var fourth = MealPolicy.Miss.after(third, 1560);
        assertEquals(1200, fourth.delay());
        assertEquals(200, MealPolicy.Miss.after(fourth, 4800).delay());
    }

    @Test void aRunNeedsAMealInThePackOrAReserve() {
        assertTrue(MealPolicy.runs(7, true, true));
        assertFalse(MealPolicy.runs(6, true, false), "vanilla stops a sprint at six");
        assertTrue(MealPolicy.runs(10, false, false));
        assertFalse(MealPolicy.runs(9, false, false));
        // Running alone never makes a traveller hungry enough to turn back.
        for (int food = 0; food <= 20; food++)
            if (MealPolicy.runs(food, false, true)) assertFalse(MealPolicy.low(food, 20), "food " + food);
    }
}
