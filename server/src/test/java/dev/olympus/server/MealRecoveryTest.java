package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MealRecoveryTest {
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

    @Test void aWoundIsWorthRottenFleshOnceNothingBetterTurnedUp() {
        assertTrue(MealPolicy.festering(17, 12, 600));
        assertTrue(MealPolicy.makesDo(16, 14.3f, 600), "stood like this for a whole day with seven pieces of rotten flesh");
        assertFalse(MealPolicy.makesDo(16, 14.3f, 599));
        assertFalse(MealPolicy.makesDo(18, 10, 5000), "already healing");
        assertFalse(MealPolicy.makesDo(16, 17, 5000), "a scratch");
        assertFalse(MealPolicy.festering(17, 12, 599));
        assertFalse(MealPolicy.festering(18, 5, 5000), "already healing");
        assertFalse(MealPolicy.festering(17, 13, 5000), "a scratch");
    }

    @Test void aHurtMinerWithoutFoodComesUp() {
        assertTrue(MealPolicy.retire(17, 9.5f, false));
        assertFalse(MealPolicy.retire(17, 9.5f, true));
        assertFalse(MealPolicy.retire(18, 3, false));
        assertFalse(MealPolicy.retire(17, 10, false));
    }

    @Test void twoPortionsArePackedForALongJob() {
        assertFalse(MealPolicy.packed(0, 1));
        assertTrue(MealPolicy.packed(1, 1));
        assertTrue(MealPolicy.packed(0, 2));
    }

    @Test void halfDeadWithoutFoodIsFrail() {
        assertTrue(MealPolicy.frail(17, 10, false));
        assertFalse(MealPolicy.frail(17, 10, true), "eat first");
        assertFalse(MealPolicy.frail(18, 7, false), "already healing");
        assertFalse(MealPolicy.frail(17, 11, false));
    }
}
