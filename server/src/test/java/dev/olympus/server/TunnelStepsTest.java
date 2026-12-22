package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class TunnelStepsTest {
    private static final List<FieldNotes.Point> STAIR = IntStream.range(0, 30).mapToObj(i -> at(i, 70 - i, 0)).toList();

    private static FieldNotes.Point at(int x, int y, int z) { return new FieldNotes.Point(x, y, z); }

    @Test void onlyATrailThatEndsAtTheDropsLeadsBack() {
        var stair = new TunnelSteps(STAIR);
        assertTrue(stair.leads(at(31, 40, 2)));
        assertFalse(stair.leads(at(60, 40, 0)), "died far from the last step");
        assertFalse(new TunnelSteps(STAIR.subList(0, 10)).leads(at(5, 65, 0)), "died at the entrance");
        assertFalse(new TunnelSteps(List.of()).leads(at(0, 0, 0)));
    }

    @Test void aSecondTryGoesOnFromTheDeepestKnownStep() {
        var stair = new TunnelSteps(STAIR);
        assertEquals(-1, stair.resume(at(-20, 71, 4)));
        assertEquals(13, stair.resume(at(12, 58, 0)), "the next step is as near as this one");
        assertEquals(29, stair.resume(at(30, 41, 0)));
    }
}
