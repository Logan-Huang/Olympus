package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FootpathsTest {
    private static final UUID ATHENA = new UUID(0, 1), APOLLO = new UUID(0, 2);

    private static List<Footpaths.Stand> route(Footpaths paths, double x, double y, double z, double gx, double gy, double gz) {
        var search = paths.search(x, y, z, gx, gy, gz, 1.5);
        for (int i = 0; i < 10_000 && !search.advance(7); i++) assertTrue(i < 9_999);
        return search.route();
    }

    @Test void theWayOutLeadsHomeAroundTheCliff() {
        var paths = new Footpaths();
        // Out from home at 0,0: east along z=0, south at x=30, back west along z=40. A cliff bars the straight line.
        for (int x = 0; x <= 30; x++) paths.step(ATHENA, x, 64, 0);
        for (int z = 1; z <= 40; z++) paths.step(ATHENA, 30, 64 - z / 8, z);
        for (int x = 29; x >= 5; x--) paths.step(ATHENA, x, 59, 40);
        var home = route(paths, 5.5, 59, 40.5, 0.5, 64, 0.5);
        assertEquals(new Footpaths.Stand(5, 59, 40), home.getFirst());
        assertTrue(home.getLast().distance(0.5, 0.5) <= 1.5);
        assertTrue(home.contains(new Footpaths.Stand(30, 64, 5)), "goes round by the way out");
        for (int i = 1; i < home.size(); i++) assertTrue(Math.abs(home.get(i).y() - home.get(i - 1).y()) <= 1);
    }

    @Test void aDropIsNoWayBackUp() {
        var paths = new Footpaths();
        for (int x = 0; x <= 10; x++) paths.step(ATHENA, x, 70, 0);
        for (int x = 11; x <= 20; x++) paths.step(ATHENA, x, 67, 0);
        assertTrue(route(paths, 20.5, 67, 0.5, 0.5, 70, 0.5).isEmpty());
        assertFalse(route(paths, 0.5, 70, 0.5, 20.5, 67, 0.5).isEmpty());
        // A teammate who found the ramp connects the two.
        for (int z = 0; z <= 6; z++) paths.step(APOLLO, 20, 67 + z / 2, z);
        for (int x = 19; x >= 5; x--) paths.step(APOLLO, x, 70, 6);
        for (int z = 5; z >= 0; z--) paths.step(APOLLO, 5, 70, z);
        assertFalse(route(paths, 15.5, 67, 0.5, 0.5, 70, 0.5).isEmpty());
    }

    @Test void swimmingFlyingAndRespawningDoNotJoinTwoPlaces() {
        var paths = new Footpaths();
        paths.step(ATHENA, 0, 64, 0);
        paths.lift(ATHENA);
        paths.step(ATHENA, 3, 64, 0);
        assertTrue(route(paths, 0.5, 64, 0.5, 3.5, 64, 0.5).size() < 2);
        paths.step(APOLLO, 100, 64, 100);
        paths.step(APOLLO, 200, 64, 100);
        assertTrue(route(paths, 100.5, 64, 100.5, 200.5, 64, 100.5).isEmpty());
    }

    @Test void aBlockedStepIsNotTriedAgain() {
        var paths = new Footpaths();
        for (int x = 0; x <= 12; x++) paths.step(ATHENA, x, 64, 0);
        paths.forget(new Footpaths.Stand(6, 64, 0), new Footpaths.Stand(7, 64, 0));
        assertTrue(route(paths, 0.5, 64, 0.5, 12.5, 64, 0.5).isEmpty());
        assertFalse(route(paths, 12.5, 64, 0.5, 0.5, 64, 0.5).isEmpty());
    }

    @Test void nobodyWalkedHere() {
        var paths = new Footpaths();
        paths.step(ATHENA, 0, 64, 0);
        assertTrue(route(paths, 40, 64, 40, 0.5, 64, 0.5).isEmpty());
    }

    @Test void memoryIsBoundedAndKeepsWhatIsStillUsed() {
        var paths = new Footpaths(1000);
        for (int round = 0; round < 40; round++) {
            for (int x = 0; x < 100; x++) paths.step(ATHENA, x, 64, 0); // the daily way
            paths.lift(ATHENA);
            for (int x = 0; x < 100; x++) paths.step(APOLLO, 1000 + round * 100 + x, 64, 0); // always new ground
            assertTrue(paths.size() <= 1000);
        }
        assertFalse(route(paths, 0.5, 64, 0.5, 99.5, 64, 0.5).isEmpty());
        assertTrue(route(paths, 1000.5, 64, 0.5, 1050.5, 64, 0.5).isEmpty());
    }
}
