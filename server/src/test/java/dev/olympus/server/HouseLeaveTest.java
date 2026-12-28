package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import carpet.patches.EntityPlayerMPFake;

import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

class HouseLeaveTest {
    private static final Skill OUT = new Skill() {
        @Override public Outcome tick(EntityPlayerMPFake p) { return Outcome.RUNNING; }
        @Override public String detail() { return "leaving"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    };
    private final HouseLeave leave = new HouseLeave();
    private int asked;

    private Supplier<Skill> way(Skill way) {
        return () -> {
            asked++;
            return way;
        };
    }

    @Test void whoeverStandsInAHouseGoesOutBeforeAnythingElse() {
        assertSame(OUT, leave.start(5, way(OUT)));
        assertTrue(leave.over(OUT, true, 60));
    }

    @Test void inTheOpenTheHousesAreAskedForOnlyNowAndThen() {
        for (int tick = 0; tick < 100; tick++) assertNull(leave.start(tick, way(null)));
        assertTrue(asked == 10, "asked " + asked + " times in 100 ticks");
    }

    @Test void aDoorThatStaysShutIsLeftAloneForAWhile() {
        leave.start(0, way(OUT));
        assertTrue(leave.over(OUT, false, 100));
        assertNull(leave.start(299, way(OUT)));
        assertSame(OUT, leave.start(300, way(OUT)));
    }

    @Test void everyOtherStepIsNoneOfItsBusiness() {
        assertFalse(leave.over(OUT, true, 0), "nobody went out");
        leave.start(0, way(null));
        assertFalse(leave.over(null, true, 0));
        assertFalse(leave.over(OUT, true, 0));
    }
}
