package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmptyTripsTest {
    @Test void anEmptyTripSpeaksForTheCrewAndTheWaitGrows() {
        var trips = new EmptyTrips();
        assertEquals(0, trips.wait("stone in sight", 100));
        trips.empty("stone in sight", 100, false);
        assertEquals(600, trips.wait("stone in sight", 100));
        assertEquals(0, trips.wait("a shaft", 100));
        // Two more who were out at the same time.
        trips.empty("stone in sight", 110, false);
        trips.empty("stone in sight", 690, false);
        assertEquals(0, trips.wait("stone in sight", 700));
        trips.empty("stone in sight", 700, false);
        assertEquals(1200, trips.wait("stone in sight", 700));
        int now = 700;
        for (int i = 0; i < 6; i++) {
            now += trips.wait("stone in sight", now);
            trips.empty("stone in sight", now, false);
        }
        assertEquals(EmptyTrips.LONGEST, trips.wait("stone in sight", now));
    }

    @Test void aLoadOrAReportEndsTheLongWait() {
        var trips = new EmptyTrips();
        int now = 0;
        for (int i = 0; i < 4; i++) {
            trips.empty("spruce_log", now, false);
            now += trips.wait("spruce_log", now);
        }
        trips.empty("spruce_log", now, true);
        assertEquals(EmptyTrips.FIRST, trips.wait("spruce_log", now));
        trips.found("spruce_log");
        assertEquals(0, trips.wait("spruce_log", now));
        trips.empty("spruce_log", now, false);
        assertEquals(EmptyTrips.FIRST, trips.wait("spruce_log", now));
    }

    @Test void aBareSpotSaysNothingAboutTheRestOfTheLand() {
        var trips = new EmptyTrips();
        var yard = new BlockPos(9, -51, 20);
        trips.empty(EmptyTrips.near("a tree", yard), 100, false);
        assertTrue(trips.wait(EmptyTrips.near("a tree", yard.east(3)), 100) > 0);
        assertEquals(0, trips.wait(EmptyTrips.near("a tree", new BlockPos(-9, -51, 20)), 100));
        assertEquals(0, trips.wait(EmptyTrips.near("a shaft for cobblestone", yard), 100));
    }

    @Test void scoutsWaitOnlyAfterAWholeRoundAndNeverLong() {
        var trips = new EmptyTrips();
        for (int i = 1; i < EmptyTrips.ROUND; i++) {
            trips.again("sand", 100 * i, EmptyTrips.ROUND);
            assertEquals(0, trips.wait("sand", 100 * i));
        }
        int now = 1000;
        for (int expected : new int[]{200, 400, 600, 600, 600}) {
            trips.again("sand", now, EmptyTrips.ROUND);
            assertEquals(expected, trips.wait("sand", now));
            now += expected;
        }
        trips.found("sand");
        trips.again("sand", now, EmptyTrips.ROUND);
        assertEquals(0, trips.wait("sand", now));
        trips.again("a shaft", now, 1);
        assertEquals(EmptyTrips.BRIEF, trips.wait("a shaft", now));
    }
}
