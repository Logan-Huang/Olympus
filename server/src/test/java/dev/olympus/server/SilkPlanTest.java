package dev.olympus.server;

import dev.olympus.server.SilkPlan.Move;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SilkPlanTest {
    private static final boolean[] NONE = {false, false, false}, THIRD = {false, false, true}, BOTH = {false, true, true};

    @Test void theCheapestOfferThatNamesItIsTaken() {
        int[] costs = {7, 16, 30};
        assertEquals(2, SilkPlan.offer(costs, THIRD, 30, 3));
        assertEquals(1, SilkPlan.offer(costs, BOTH, 30, 3));
        assertEquals(-1, SilkPlan.offer(costs, THIRD, 29, 3));
        assertEquals(-1, SilkPlan.offer(costs, THIRD, 30, 2));
        assertEquals(Move.TAKE, SilkPlan.next(costs, BOTH, 16, 2, SilkPlan.LOOKS, 0));
    }

    @Test void aVisitCanPayForMostOfItsLooks() {
        int[] costs = {7, 16, 30};
        int levels = SilkPlan.START, looks = 0;
        while (SilkPlan.next(costs, NONE, levels, 64, looks, 64) == Move.AGAIN) {
            levels--;
            looks++;
        }
        assertTrue(looks >= 10 && looks <= SilkPlan.LOOKS, looks + " looks");
    }

    @Test void anotherLookHasToBePayableAndWorthIt() {
        int[] costs = {7, 16, 30};
        assertEquals(Move.AGAIN, SilkPlan.next(costs, NONE, 20, 5, 0, 3));
        assertEquals(Move.STOP, SilkPlan.next(costs, NONE, 20, 5, SilkPlan.LOOKS, 3));
        assertEquals(Move.STOP, SilkPlan.next(costs, NONE, 20, 5, 0, 0));
        assertEquals(Move.STOP, SilkPlan.next(costs, NONE, 20, 1, 0, 3));
        assertEquals(Move.STOP, SilkPlan.next(costs, NONE, SilkPlan.WORTH, 5, 0, 3));
        // A bare table: nothing is spent on it.
        assertEquals(Move.WEAK, SilkPlan.next(new int[]{2, 5, 8}, NONE, 40, 20, 0, 9));
    }
}
