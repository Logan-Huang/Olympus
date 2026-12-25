package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CutPillarsTest {
    @Test void aTopThatDidNotShowTheBlockIsNotClimbedAgain() {
        var pillars = new CutPillars<String>();
        pillars.climb("face");
        assertFalse(pillars.blind("face", "west"));
        assertTrue(pillars.again("face", "west"));
        assertTrue(pillars.blind("face", "west"));
        assertFalse(pillars.blind("face", "east"));
        assertFalse(pillars.blind("other", "west"));
    }

    @Test void afterThreePlacesTheBlockIsForSomebodyElse() {
        var pillars = new CutPillars<String>();
        int climbs = 0;
        do {
            pillars.climb("face");
            assertTrue(++climbs <= CutPillars.PLACES, "up and down for ever");
        } while (pillars.again("face", "top " + climbs));
        assertEquals(CutPillars.PLACES, climbs);
        // Somebody who gets the block again later has one more place at a time.
        pillars.climb("face");
        assertFalse(pillars.again("face", "a fourth"));
    }

    @Test void aPillarFromOtherWorkSaysNothingAboutTheBlock() {
        var pillars = new CutPillars<String>();
        pillars.climb("face");
        pillars.again("face", "west");
        assertTrue(pillars.again("prop", "west"));
        pillars.climb("prop");
        assertFalse(pillars.blind("prop", "west"));
        assertFalse(pillars.blind("face", "west"));
    }
}
