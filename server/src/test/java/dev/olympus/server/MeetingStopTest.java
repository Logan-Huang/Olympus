package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeetingStopTest {
    @Test void aCutIsFinishedAndTheNextWalkPauses() {
        var stop = new MeetingStop(100);
        assertFalse(stop.hold(101, false, true), "mining goes on");
        assertFalse(stop.standing());
        assertTrue(stop.hold(140, true, true));
        assertTrue(stop.hold(141, false, true), "standing still now");
        assertTrue(stop.standing());
    }

    @Test void theWaitIsShort() {
        var stop = new MeetingStop(0);
        assertTrue(stop.hold(5, true, true));
        assertTrue(stop.hold(5 + MeetingStop.STAND, false, true));
        assertFalse(stop.hold(6 + MeetingStop.STAND, false, true));
        assertFalse(stop.hold(7 + MeetingStop.STAND, true, true), "nobody is stopped twice for one meeting");
    }

    @Test void nobodyWaitsForADonorWhoLeftOrFinished() {
        var gone = new MeetingStop(0);
        assertTrue(gone.hold(1, true, true));
        assertFalse(gone.hold(2, false, false));
        assertTrue(gone.over());
        var done = new MeetingStop(0);
        assertTrue(done.hold(1, true, true));
        done.end();
        assertFalse(done.hold(2, true, true));
        assertFalse(new MeetingStop(0).hold(MeetingStop.ASK + 1, true, true));
    }
}
