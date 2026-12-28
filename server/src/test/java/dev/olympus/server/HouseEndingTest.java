package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HouseEndingTest {
    private static final String STEP = "cannot get at 1 leftover block at 153, 67, 197";

    @Test void aWholeHouseWithAStepOfTheCrewLeftIsFinished() {
        assertEquals("It is finished, but the crew " + STEP + ".", SchematicBuild.ending(true, STEP, null));
    }

    @Test void aHouseWithoutOneOfItsBlocksHasStopped() {
        assertEquals("Work stopped: " + STEP + ".", SchematicBuild.ending(false, STEP, "waiting for supports"));
        assertEquals("Work stopped: waiting for supports.", SchematicBuild.ending(false, null, "waiting for supports"));
        assertEquals("Work stopped.", SchematicBuild.ending(false, null, null));
        // Told to stop, with nothing left behind.
        assertEquals("Work stopped.", SchematicBuild.ending(true, null, null));
    }
}
