package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class StuckUpTest {
    @Test void aHurtBuilderWithoutFoodTakesTheDropAfterTenSeconds() {
        var stuck = new StuckUp();
        // Seven blocks down from the gable cost four.
        for (int now = 1_000; now < 1_200; now += 100) assertFalse(ShelfDescent.bears(12, 16, 4, 7, stuck.left(false, false, now)));
        assertTrue(ShelfDescent.bears(12, 16, 4, 7, stuck.left(false, false, 1_200)));
        assertFalse(ShelfDescent.bears(10, 16, 4, 7, stuck.left(false, false, 1_300)), "six left are too few");
    }

    @Test void aMealComesFirst() {
        var stuck = new StuckUp();
        for (int now = 0; now < 1_200; now += 100) assertEquals(StuckUp.LEFT, stuck.left(true, false, now));
        assertEquals(StuckUp.LAST, stuck.left(true, false, 1_200));
    }

    @Test void nobodyDropsHurtBesideAMonster() {
        var stuck = new StuckUp();
        for (int now = 0; now < 2_000; now += 100) assertEquals(StuckUp.LEFT, stuck.left(false, true, now));
        assertEquals(StuckUp.LAST, stuck.left(false, false, 2_000));
    }

    @Test void theNextTimeUpThereCountsAnew() {
        var stuck = new StuckUp();
        stuck.left(false, false, 0);
        assertEquals(StuckUp.LAST, stuck.left(false, false, 200));
        assertEquals(StuckUp.LEFT, stuck.left(false, false, 700));
    }
}
