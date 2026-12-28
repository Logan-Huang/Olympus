package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class RootedTest {
    @Test void threeWalksThatEndWhereTheyBegan() {
        var rooted = new Rooted();
        for (int walk = 0; walk < 3; walk++) {
            assertFalse(rooted.stuck(1_000), "after " + walk);
            for (int t = 0; t < 61; t++) rooted.at(7, true);
            rooted.failed();
        }
        assertTrue(rooted.stuck(1_000));
        rooted.at(8, true);
        assertFalse(rooted.stuck(1_000), "it has got away");
    }

    /** A step that a mate stands on fails at once, and three times in a row. */
    @Test void threeQuickRefusalsAreNone() {
        var rooted = new Rooted();
        for (int walk = 0; walk < 3; walk++) {
            rooted.at(7, true);
            rooted.failed();
        }
        assertFalse(rooted.stuck(1_000));
    }

    @Test void walksWithoutAnEnd() {
        var rooted = new Rooted();
        for (int t = 0; t < 399; t++) rooted.at(7, true);
        assertFalse(rooted.stuck(1_000));
        rooted.at(7, true);
        assertTrue(rooted.stuck(1_000));
        rooted.clear();
        rooted.at(7, true);
        assertFalse(rooted.stuck(1_000), "it has laid a block from there");
    }

    /** Whoever stands still in the last gap is asked every few ticks. The first time counts, and only while it stays. */
    @Test void askedForItsPlaceAndStillThere() {
        var rooted = new Rooted();
        for (int now = 100; now < 500; now += 10) {
            rooted.at(7, false);
            rooted.asked(now);
            assertFalse(rooted.stuck(now), "at " + now);
        }
        assertTrue(rooted.stuck(500));
        rooted.at(8, false);
        rooted.at(7, false);
        rooted.asked(600);
        assertFalse(rooted.stuck(600), "another visit");
    }

    /** At a bench or waiting for a gift, in the way of somebody who has gone on with something else long ago. */
    @Test void nobodyWaitsForThePlaceAnyMore() {
        var rooted = new Rooted();
        rooted.at(7, false);
        rooted.asked(100);
        for (int now = 100; now < 900; now++) {
            rooted.at(7, false);
            assertFalse(rooted.stuck(now), "at " + now);
        }
        rooted.asked(900);
        assertFalse(rooted.stuck(900), "asked anew");
    }
}
