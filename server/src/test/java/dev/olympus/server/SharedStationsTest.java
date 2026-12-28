package dev.olympus.server;

import dev.olympus.server.SharedStations.Station;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SharedStationsTest {
    private static final String HERE = "minecraft:overworld";
    private final SharedStations stations = new SharedStations();

    private static Station oven(int x, int y, int z) { return new Station(HERE, true, x, y, z); }
    private List<Station> near(int now) { return stations.near(HERE, true, false, 0, 64, 0, now); }

    @Test void offersTheNearestOfTheRightKind() {
        stations.learn(oven(10, 64, 0));
        stations.learn(oven(3, 65, 0));
        stations.learn(new Station(HERE, false, 1, 64, 0));
        stations.learn(new Station("minecraft:the_nether", true, 2, 64, 0));
        assertEquals(List.of(oven(3, 65, 0), oven(10, 64, 0)), near(0));
    }

    /** The table of the lodge on the bank in the north, ten blocks away, and the one in front of the house. */
    @Test void oneOnTheLevelIsNearerThanOneOnABank() {
        stations.learn(oven(2, 68, -10));
        stations.learn(oven(-7, 64, 9));
        assertEquals(List.of(oven(-7, 64, 9), oven(2, 68, -10)), near(0));
        stations.learn(oven(0, 65, 11));
        assertEquals(oven(0, 65, 11), near(0).getFirst(), "a step is no climb");
        stations.learn(oven(0, 67, 3));
        assertEquals(oven(0, 65, 11), near(0).getFirst(), "11 against 3 and a climb of two");
    }

    @Test void staysWithinAShortWalk() {
        stations.learn(oven(SharedStations.RANGE, 64, 0));
        stations.learn(oven(SharedStations.RANGE, 64, 1));
        stations.learn(oven(2, 64 + SharedStations.HEIGHT + 1, 0));
        assertEquals(List.of(oven(SharedStations.RANGE, 64, 0)), near(0));
    }

    @Test void aMissCountsForEverybodyAndForLongerEachTime() {
        var shut = oven(5, 64, 0);
        stations.learn(shut);
        stations.learn(oven(9, 64, 0));
        int now = 100;
        for (int pause = SharedStations.FIRST; pause < SharedStations.LONGEST; pause *= 2) {
            assertEquals(pause, stations.missed(shut, now));
            // Setting it up again or finishing it once more opens no way to it.
            stations.learn(shut);
            assertEquals(List.of(oven(9, 64, 0)), near(now + pause - 1));
            assertEquals(2, near(now += pause).size());
        }
        assertEquals(SharedStations.LONGEST, stations.missed(shut, now));
        assertEquals(SharedStations.LONGEST, stations.missed(shut, now));
    }

    @Test void whoGetsThereOpensItForTheOthers() {
        stations.learn(oven(5, 64, 0));
        stations.missed(oven(5, 64, 0), 0);
        stations.missed(oven(5, 64, 0), 0);
        stations.reached(oven(5, 64, 0));
        assertEquals(1, near(0).size());
        assertEquals(SharedStations.FIRST, stations.missed(oven(5, 64, 0), 0));
    }

    @Test void aStationInAHouseIsOnlyForWhoKnowsAWayIn() {
        stations.learnIndoor(oven(3, 64, 0));
        stations.learn(oven(9, 64, 0));
        assertEquals(List.of(oven(9, 64, 0)), near(0));
        assertEquals(List.of(oven(3, 64, 0), oven(9, 64, 0)), stations.near(HERE, true, true, 0, 64, 0, 0));
        stations.missed(oven(3, 64, 0), 0);
        assertEquals(List.of(oven(9, 64, 0)), stations.near(HERE, true, true, 0, 64, 0, 0));
        // Somebody else's own station may stand in the same cell later on.
        stations.forget(oven(3, 64, 0));
        stations.learn(oven(3, 64, 0));
        assertEquals(2, near(0).size());
    }

    @Test void aNewServerCountsFromZero() {
        stations.learn(oven(5, 64, 0));
        stations.missed(oven(5, 64, 0), 50_000);
        assertEquals(1, near(10).size());
    }

    @Test void forgetsTheOldestAndWhatIsGone() {
        for (int i = 0; i <= SharedStations.LIMIT; i++) stations.learn(oven(0, 64, i % 20 + 1000 * (i / 20)));
        assertFalse(near(0).contains(oven(0, 64, 0)));
        assertTrue(near(0).contains(oven(0, 64, 1)));
        stations.forget(oven(0, 64, 1));
        assertFalse(near(0).contains(oven(0, 64, 1)));
    }
}
