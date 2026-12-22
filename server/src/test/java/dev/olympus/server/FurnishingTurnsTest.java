package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FurnishingTurnsTest {
    private final Agent ares = new Agent("Ares", "Ares");
    private final Agent athena = new Agent("Athena", "Athena");
    private final Furnishings.Turns room = new Furnishings.Turns();

    @Test void aFailedCrossingOnlyDelaysTheWalkerAtThatHouse() {
        room.missedBank(ares, 500);
        assertFalse(room.tryBank(ares, 1699));
        assertTrue(room.tryBank(athena, 505));
        assertTrue(room.ready(ares, 505));
        assertTrue(new Furnishings.Turns().tryBank(ares, 505));
        assertTrue(room.tryBank(ares, 1700));
    }

    @Test void failedApproachLetsAnotherResidentEnter() {
        assertTrue(room.ready(ares, 0));
        room.finish(ares, 500, 0, false);
        assertFalse(room.ready(athena, 505));
        assertTrue(room.ready(athena, 510));
        assertFalse(room.ready(ares, 510));
        assertTrue(room.ready(ares, 1700));
    }

    @Test void paidWorkLeavesTimeToClearTheAisle() {
        room.finish(ares, 500, 1, true);
        assertFalse(room.ready(athena, 650));
        assertTrue(room.ready(athena, 660));
        assertTrue(room.ready(ares, 660));
    }

    @Test void blockedRoomPreventsADoorRushButOnlyDelaysTheSameWorkerLongTerm() {
        room.finish(ares, 200, 0, true);
        assertFalse(room.ready(athena, 240));
        assertTrue(room.ready(athena, 280));
        assertFalse(room.ready(ares, 280));
    }
}
