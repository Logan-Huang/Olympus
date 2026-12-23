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
}
