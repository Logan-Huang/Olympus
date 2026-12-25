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

    /** The site lies in a cut, eight blocks below the slope beside it. Somebody has walked out of it and up the hill. */
    private static Footpaths cut() {
        var paths = new Footpaths();
        for (int x = 13; x >= -4; x--) paths.step(ATHENA, x, 91, 6);
        for (int z = 7; z <= 16; z++) paths.step(ATHENA, -4, 91, z);
        for (int x = -3; x <= 22; x++) paths.step(ATHENA, x, 91 + (x + 4) / 3, 16);
        return paths;
    }

    private static List<Footpaths.Stand> overland(Footpaths paths, double x, double y, double z, double gx, double gz) {
        return overland(paths, x, y, z, gx, gz, Double.POSITIVE_INFINITY);
    }

    private static List<Footpaths.Stand> overland(Footpaths paths, double x, double y, double z, double gx, double gz, double nearest) {
        var search = paths.overland(x, y, z, gx, gz, 3, nearest);
        for (int i = 0; i < 10_000 && !search.advance(7); i++) assertTrue(i < 9_999);
        return search.route();
    }

    @Test void aColumnIsReachedAtWhateverHeightItsGroundLies() {
        var paths = cut();
        assertTrue(route(paths, 13.5, 91, 6.5, 22.5, 91, 16.5).isEmpty(), "at the height of the site there is only the inside of the hill");
        assertEquals(new Footpaths.Stand(19, 98, 16), overland(paths, 13.5, 91, 6.5, 22.5, 16.5).getLast());
    }

    @Test void whereNobodyHasBeenTheNearestPlaceWillDo() {
        assertEquals(new Footpaths.Stand(22, 99, 16), overland(cut(), 13.5, 91, 6.5, 34.5, 16.5).getLast());
        assertTrue(overland(cut(), 13.5, 91, 6.5, 13.5, -10.5).isEmpty(), "nothing known is nearer than here");
    }

    @Test void aMineUnderTheColumnIsNotItsGround() {
        var paths = new Footpaths();
        for (int x = 0; x <= 30; x++) {
            boolean roof = x > 5;
            paths.step(ATHENA, x, 64, 0, () -> roof);
        }
        assertEquals(new Footpaths.Stand(5, 64, 0), overland(paths, 0.5, 64, 0.5, 30.5, 0.5).getLast());
        for (int x = 30; x >= 0; x--) paths.step(APOLLO, x, 64, 0);
        assertEquals(new Footpaths.Stand(27, 64, 0), overland(paths, 0.5, 64, 0.5, 30.5, 0.5).getLast(), "the roof is gone");
    }

    /** A ravine crosses the way. The walk came to its rim at 0 and went along it to 22, where the way round begins. */
    @Test void aWalkDoesNotGoBackToWhereItHasBeen() {
        var paths = new Footpaths();
        for (int z = 0; z <= 22; z++) paths.step(ATHENA, 15, 64, z);
        assertEquals(new Footpaths.Stand(15, 64, 0), overland(paths, 15.5, 64, 22.5, 52.5, 0.5).getLast());
        assertTrue(overland(paths, 15.5, 64, 22.5, 52.5, 0.5, 37).isEmpty());
        // What somebody else has walked beyond that place still helps.
        for (int x = 15; x <= 30; x++) paths.step(APOLLO, x, 64, x == 15 ? 22 : 23);
        for (int z = 23; z >= 4; z--) paths.step(APOLLO, 30, 64, z);
        assertEquals(new Footpaths.Stand(30, 64, 4), overland(paths, 15.5, 64, 22.5, 52.5, 0.5, 37).getLast());
    }

    @Test void outOfTheCutOnTheSideThatSuitsTheGoal() {
        var ring = new SiteRing(new net.minecraft.core.BlockPos(0, 0, 0), new net.minecraft.core.BlockPos(25, 8, 13));
        var paths = new Footpaths();
        // Two ways out of the floor at 20, 6: west by the mouth, and up a stair to the north.
        for (int x = 20; x >= -14; x--) paths.step(ATHENA, x, 64, 6);
        for (int z = 6; z >= -10; z--) paths.step(APOLLO, 20, 64 + Math.max(0, 6 - z) / 2, z);
        for (var goal : new int[][]{{60, -5, -7}, {-60, 6, 6}}) {
            var search = paths.leaving(ring, 20.5, 64, 6.5, goal[0], goal[1]);
            while (!search.advance(7)) { }
            var end = search.route().getLast();
            assertTrue(ring.past(end.x(), end.z()));
            assertEquals(goal[2], end.z(), "to " + goal[0]);
        }
        var none = new Footpaths().leaving(ring, 20.5, 64, 6.5, 60, 0);
        assertTrue(none.advance(1) && none.route().isEmpty());
    }
}
