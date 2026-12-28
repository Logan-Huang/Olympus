package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SoakTest {
    /** The reflex has the body whenever the job does not. Somebody at work in a shallow stream is in the job's hands every few ticks. */
    @Test void whoeverWorksInAShallowStreamIsLeftAlone() {
        var soak = new HoleWatch.Soak();
        for (int tick = 0; tick < 200; tick++) {
            soak.job(true, true, true);
            assertFalse(soak.enough());
        }
        for (int tick = 0; tick < 1_000; tick++) {
            if (tick % 40 == 0) soak.job(false, true, true);
            else soak.reflex();
            assertFalse(soak.enough());
        }
    }

    @Test void whoeverOnlySwimsAgainstTheStreamWadesOut() {
        var soak = new HoleWatch.Soak();
        for (int tick = 1; tick < HoleWatch.Soak.LONG; tick++) soak.reflex();
        assertFalse(soak.enough());
        soak.reflex();
        assertTrue(soak.enough());
        soak.afresh();
        assertFalse(soak.enough());
    }

    /** Bobbing takes the head and the feet out of the water for a tick now and then. */
    @Test void aHopIsNobodysWork() {
        var soak = new HoleWatch.Soak();
        for (int tick = 0; tick < 220; tick++) {
            if (tick % 12 == 11) soak.job(false, false, true);
            else soak.reflex();
        }
        assertTrue(soak.enough());
    }

    /** Poseidon came down on the own step once a second for 1,167 ticks, without a job. */
    @Test void aTickOnTheStepWithoutAJobIsNoWorkEither() {
        var soak = new HoleWatch.Soak();
        for (int tick = 0; tick < 230; tick++) {
            if (tick % 20 == 19) soak.job(true, false, false);
            else soak.reflex();
        }
        assertTrue(soak.enough());
        for (int tick = 1; tick < HoleWatch.Soak.REST; tick++) soak.job(true, false, false);
        assertTrue(soak.enough());
        soak.job(true, false, false);
        assertFalse(soak.enough());
    }
}
