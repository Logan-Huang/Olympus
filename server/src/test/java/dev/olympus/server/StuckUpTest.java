package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class StuckUpTest {
    @Test void aPeckishBuilderTakesTheDropAfterTenSeconds() {
        var stuck = new StuckUp();
        // Seven blocks down from the gable cost four. With 17 food nobody eats, and nobody heals.
        for (int now = 1_000; now < 1_200; now += 100) assertFalse(ShelfDescent.leaps(20, 17, false, stuck.waited(now)));
        assertTrue(ShelfDescent.leaps(20, 17, false, stuck.waited(1_200)));
        assertFalse(ShelfDescent.leaps(20, 11, false, stuck.waited(1_300)), "too hungry to heal at all");
    }

    @Test void nobodyDropsBesideAMonster() {
        assertFalse(ShelfDescent.leaps(20, 20, true, 5_000));
    }

    @Test void theNextTimeUpThereCountsAnew() {
        var stuck = new StuckUp();
        assertEquals(0, stuck.waited(0));
        assertEquals(200, stuck.waited(200));
        assertEquals(0, stuck.waited(700));
    }

    @Test void aHurtBuilderWithoutFoodTakesTheDropAfterAMinute() {
        var stuck = new StuckUp();
        // Seven blocks down from the gable cost four.
        for (int now = 1_000; now < 2_200; now += 100) assertFalse(drops(12, 16, stuck.waited(now)));
        assertTrue(drops(12, 16, stuck.waited(2_200)));
        assertFalse(drops(10, 16, stuck.waited(2_300)), "six left are too few");
    }

    @Test void afterTwoStepsThatCameToNothingAnotherPlaceIsNext() {
        var stuck = new StuckUp();
        assertFalse(stuck.barren(7, 0));
        stuck.refused(7, 100);
        assertFalse(stuck.barren(7, 100), "once may have been a mate in the way");
        stuck.refused(7, 200);
        assertTrue(stuck.barren(7, 201));
        assertFalse(stuck.barren(8, 201), "nothing is known of that one");
        assertFalse(stuck.barren(7, 200 + StuckUp.ELSEWHERE));
        stuck.refused(8, 300);
        assertFalse(stuck.barren(8, 301));
    }

    private static boolean drops(double health, int food, int waited) {
        return ShelfDescent.leaps(health, food, false, waited) && ShelfDescent.bears(health, food, 4, 7, StuckUp.left(waited));
    }
}
