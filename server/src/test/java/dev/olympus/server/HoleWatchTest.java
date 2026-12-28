package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HoleWatchTest {
    /** Ticks at which the line is written while the feet follow {@code x} and a job fails every fifty ticks. */
    private static java.util.List<Integer> said(int ticks, int every, java.util.function.IntUnaryOperator x) {
        var still = new HoleWatch.Standstill();
        var said = new java.util.ArrayList<Integer>();
        for (int now = 1; now <= ticks; now++) {
            still.feet(x.applyAsInt(now), 0, now);
            if (now % every != 0) continue;
            still.fails++;
            if (still.says(now)) said.add(now);
        }
        return said;
    }

    @Test void whoeverStaysAndFailsIsNamedOnce() { assertEquals(java.util.List.of(1250), said(9_000, 50, now -> 134)); }

    @Test void toAndFroBetweenTwoCellsIsNoWay() { assertEquals(1, said(9_000, 50, now -> 139 + now / 100 % 2).size()); }

    @Test void whoeverGetsAwayBeginsAnew() {
        assertTrue(said(9_000, 50, now -> now / 1_000 * 10).isEmpty());
        assertEquals(2, said(6_000, 50, now -> now / 3_000 * 10).size());
    }

    /** A smelter stands there for as long and has work. */
    @Test void aFewFailuresAreNoStandstill() { assertTrue(said(3_999, 1_000, now -> 0).isEmpty()); }

    /** The mark is set under water and stays set while the way out has no turn. With the head out it must not hold anybody. */
    @Test void theWayOutHasTheControlsAgainAsSoonAsTheHeadIsOut() {
        assertTrue(HoleWatch.hangs(true, true));
        assertFalse(HoleWatch.hangs(false, true));
        assertFalse(HoleWatch.hangs(true, false));
        assertFalse(HoleWatch.hangs(false, false));
    }
}
