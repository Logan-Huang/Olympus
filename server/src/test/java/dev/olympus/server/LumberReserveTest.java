package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class LumberReserveTest {
    @Test void spareShiftsKeepTheOldReserveAndStopAtTheNewTarget() {
        for (var role : java.util.List.of("Hermes", "Artemis", "Atlas", "Athena", "Apollo", "Demeter", "Ares")) {
            var goal = LumberReserve.forRole(role);
            int logs = goal.minimum(), boards = role.equals("Athena") ? 32 : 16;
            assertEquals(0, goal.mill(logs, boards));
            assertTrue(goal.gather(logs, boards) > 0);
            for (int i = 0; i < 20; i++) {
                int saw = goal.mill(logs, boards);
                int harvest = saw == 0 ? goal.gather(logs, boards) : 0;
                assertTrue(saw <= 4 && harvest <= 4);
                logs += harvest - saw;
                boards += saw * 4;
                assertTrue(logs >= goal.minimum());
            }
            assertEquals(goal.posts(), logs);
            assertEquals(goal.boards(), boards);
            assertEquals(0, goal.gather(logs, boards));
            assertEquals(0, goal.mill(logs, boards));
        }
    }
}
