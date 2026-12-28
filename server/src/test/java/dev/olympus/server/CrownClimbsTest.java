package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CrownClimbsTest {
    @Test void whatOneFoundOutGoesForTheRestOfTheCrown() {
        var crowns = new CrownClimbs();
        assertEquals(0, crowns.height(157, 74, 202, 100), "nobody knows");
        crowns.failed(157, 74, 202, 4, 100);
        assertEquals(4, crowns.height(157, 74, 202, 200));
        assertEquals(5, crowns.height(158, 75, 204, 200));
        assertEquals(2, crowns.height(155, 72, 203, 200));
        assertEquals(0, crowns.height(156, 70, 202, 200), "within reach from the ground");
        assertEquals(0, crowns.height(161, 74, 202, 200), "another tree on other ground");
    }

    @Test void theNearestAndTheLatestAnswerCounts() {
        var crowns = new CrownClimbs();
        crowns.failed(0, 70, 0, 2, 0);
        crowns.failed(4, 70, 0, 6, 0);
        assertEquals(2, crowns.height(1, 70, 0, 10));
        assertEquals(6, crowns.height(3, 70, 0, 10));
        crowns.failed(0, 70, 0, 3, 50);
        assertEquals(3, crowns.height(0, 70, 0, 60), "somebody has dug away the ground under it");
    }

    @Test void anAnswerGrowsOldAndTheListStaysShort() {
        var crowns = new CrownClimbs();
        crowns.failed(0, 70, 0, 2, 0);
        assertEquals(0, crowns.height(0, 70, 0, CrownClimbs.HOLDS));
        for (int i = 0; i <= CrownClimbs.MOST; i++) crowns.failed(100 * i, 70, 0, 2, 0);
        assertEquals(0, crowns.height(0, 70, 0, 1));
        assertEquals(2, crowns.height(100, 70, 0, 1));
    }
}
