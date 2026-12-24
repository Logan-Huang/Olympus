package dev.olympus.server;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StationPlanTest {
    /** Flat ground whose surface is at y = 0. Digits are open blocks of that material, '#' stands already. */
    private static final class Yard implements StationPlan.Site {
        final Map<Long, Integer> open = new HashMap<>();
        final Map<Integer, int[]> at = new HashMap<>();
        final Map<Integer, Integer> sides = new HashMap<>(), looks = new HashMap<>();
        final Set<Long> solid = new HashSet<>(), taken = new HashSet<>(), shut = new HashSet<>();
        StationPlan.Body from;
        int stock = 999, climb;

        static long key(int x, int y, int z) { return (x + 512L) << 40 | (y + 512L) << 20 | z + 512L; }
        int open(int x, int y, int z, int ignored) {
            int t = at.size();
            open.put(key(x, y, z), t);
            at.put(t, new int[]{x, y, z});
            return t;
        }
        void solid(int x, int y, int z, int ignored) { solid.add(key(x, y, z)); }

        @Override public int open(int x, int y, int z) { return open.getOrDefault(key(x, y, z), -1); }
        @Override public boolean waits(int t) { var c = at.get(t); return open.containsKey(key(c[0], c[1] - 1, c[2])); }
        @Override public int sides(int t) { return sides.getOrDefault(t, StationPlan.ALL); }
        @Override public int look(int t) { return looks.getOrDefault(t, -1); }
        @Override public int item(int t) { return 0; }
        @Override public int stock(int item) { return stock; }
        @Override public boolean solid(int x, int y, int z) { return y < 0 || solid.contains(key(x, y, z)); }
        @Override public double way(int x, int y, int z) {
            return y == from.y() && x == from.x() && z == from.z() || solid(x, y - 1, z) && !solid(x, y, z) && !solid(x, y + 1, z)
                    && open(x, y + 1, z) < 0 && !shut.contains(key(x, y, z))
                    ? StationPlan.WALK * (Math.abs(x - from.x()) + Math.abs(z - from.z())) + StationPlan.DOWN * Math.max(0, from.y() - y) : -1;
        }
        @Override public int climb(int x, int y, int z) { return climb; }
        @Override public boolean room(int x, int y, int z) { return !solid(x, y, z) && open(x, y, z) < 0; }
        @Override public boolean taken(int x, int z) { return taken.contains(key(x, 0, z)); }

        StationPlan.Station best(StationPlan.Body body, int climb) {
            int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (var c : at.values()) for (int i = 0; i < 3; i++) { lo[i] = Math.min(lo[i], c[i]); hi[i] = Math.max(hi[i], c[i]); }
            from = body;
            this.climb = climb;
            var found = StationPlan.find(this, body, lo, hi, 4);
            return found.isEmpty() ? null : found.getFirst();
        }
    }

    private static StationPlan.Body ground(int x, int z) { return new StationPlan.Body(x, 0, z, true); }

    private static boolean has(StationPlan.Station s, int target) { return Arrays.stream(s.cells()).anyMatch(t -> t == target); }

    @Test void laysAWholePieceOfWallFromOnePlace() {
        var yard = new Yard();
        for (int y = 0; y < 4; y++) for (int x = 0; x < 20; x++) yard.open(x, y, 0, 0);
        // Nothing stands beside the upper courses, so only the top of the wall can be clicked: two courses from here.
        var s = yard.best(ground(3, 3), 0);
        assertEquals(0, s.height());
        assertTrue(s.cells().length >= 12, "only " + s.cells().length);
        assertTrue(Math.abs(s.z()) <= 3 && s.z() != 0);
        for (int x = 0; x < 20; x++) for (int y = 0; y < 2; y++) { yard.open.remove(Yard.key(x, y, 0)); yard.solid(x, y, 0, 0); }
        // The other two from a block or two up, or from the ground at the end where another wall stands.
        int up = yard.best(ground(9, 3), 6).height();
        assertTrue(up == 1 || up == 2, "height " + up);
        for (int y = 0; y < 4; y++) yard.solid(20, y, 0, 0);
        assertEquals(0, yard.best(ground(18, 3), 6).height());
    }

    @Test void onePillarServesTheUpperCoursesInsteadOfOneForEachBlock() {
        var yard = new Yard();
        for (int x = 0; x < 20; x++) for (int y = 0; y < 4; y++) yard.solid(x, y, 0, 0);
        for (int y = 4; y < 8; y++) for (int x = 0; x < 20; x++) yard.open(x, y, 0, 0);
        var s = yard.best(ground(3, 3), 12);
        assertTrue(s.height() >= 1 && s.height() <= 6, "height " + s.height());
        // The first stop may be a small one. From there it goes on up the same pillar, for all that is in reach of it.
        int x = s.x(), z = s.z(), base = s.base(), total = 0, top = s.y();
        while (s != null && s.x() == x && s.z() == z) {
            assertTrue(s.y() >= top);
            top = s.y();
            total += s.cells().length;
            for (int t : s.cells()) {
                var c = yard.at.get(t);
                yard.open.remove(Yard.key(c[0], c[1], c[2]));
                yard.solid(c[0], c[1], c[2], 0);
            }
            for (int y = base; y < top; y++) yard.solid(x, y, z, 0);
            s = yard.best(new StationPlan.Body(x, top, z, true), 12);
        }
        assertTrue(total >= 24, "only " + total);
        assertTrue(top - base <= 7, "height " + (top - base));
    }

    @Test void staysOnThePillarAndGoesUpWithTheWall() {
        var yard = new Yard();
        for (int x = 0; x < 9; x++) for (int y = 0; y < 6; y++) yard.solid(x, y, 0, 0);
        for (int y = 6; y < 9; y++) for (int x = 0; x < 9; x++) yard.open(x, y, 0, 0);
        for (int y = 0; y < 4; y++) yard.solid(4, y, 2, 0);
        var s = yard.best(new StationPlan.Body(4, 4, 2, true), 12);
        assertEquals(4, s.x());
        assertEquals(2, s.z());
        assertEquals(4, s.base());
        assertTrue(s.y() > 4);
    }

    @Test void aLyingLogNeedsANeighborAtItsEnd() {
        var yard = new Yard();
        for (int x = 0; x < 5; x++) yard.solid(x, 0, 0, 0);
        int first = yard.open(1, 1, 0, 0), second = yard.open(2, 1, 0, 0);
        yard.sides.put(first, 1 << 4 | 1 << 5);
        yard.sides.put(second, 1 << 4 | 1 << 5);
        assertNull(yard.best(ground(6, 3), 3));
        yard.solid(3, 1, 0, 0);
        var s = yard.best(ground(6, 3), 3);
        assertArrayEquals(new int[]{second, first}, s.cells());
    }

    @Test void stairsAreLaidWhileLookingTheRightWay() {
        var yard = new Yard();
        yard.solid(0, 0, 0, 0);
        int stair = yard.open(0, 1, 0, 0);
        yard.looks.put(stair, 5);
        var s = yard.best(ground(4, 0), 3);
        assertTrue(s.x() < 0 && Math.abs(s.z()) <= -s.x());
        assertTrue(has(s, stair));
    }

    @Test void aWallBetweenHidesTheRoomBehindIt() {
        var yard = new Yard();
        for (int x = -6; x <= 6; x++) for (int y = 0; y < 6; y++) yard.solid(x, y, 0, 0);
        int inside = yard.open(0, 0, 2, 0);
        var s = yard.best(ground(0, -2), 0);
        assertTrue(s.z() > 0);
        assertTrue(has(s, inside));
    }

    @Test void aPlaceNobodyCanWalkToIsNoPlace() {
        var yard = new Yard();
        yard.open(0, 0, 0, 0);
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) if (z >= 0) yard.shut.add(Yard.key(x, 0, z));
        assertTrue(yard.best(ground(0, -6), 0).z() < 0);
    }

    @Test void doesNotCountMoreThanThePackHolds() {
        var yard = new Yard();
        for (int x = 0; x < 9; x++) yard.open(x, 0, 0, 0);
        yard.stock = 3;
        assertEquals(3, yard.best(ground(4, 2), 0).cells().length);
    }

    @Test void leavesAPlaceSomebodyElseIsAt() {
        var yard = new Yard();
        yard.open(0, 0, 0, 0);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) if (z != 1 || x != 0) yard.taken.add(Yard.key(x, 0, z));
        var s = yard.best(ground(0, 3), 0);
        assertEquals(0, s.x());
        assertEquals(1, s.z());
    }

    @Test void aSmallFloorIsLaidFromOneSpotWithoutStandingInTheWay() {
        var yard = new Yard();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) yard.open(x, 0, z, 0);
        var s = yard.best(ground(2, 6), 0);
        assertTrue(s.cells().length >= 14, "only " + s.cells().length);
        for (int t : s.cells()) assertFalse(yard.at.get(t)[0] == s.x() && yard.at.get(t)[2] == s.z());
    }

    @Test void isBoundedOnALargeSite() {
        var yard = new Yard();
        for (int y = 0; y < 12; y++) for (int x = 0; x < 21; x++) for (int z = 0; z < 21; z++) yard.open(x, y, z, 0);
        var clock = java.lang.management.ManagementFactory.getThreadMXBean();
        for (int i = 0; i < 20; i++) yard.best(ground(-2, 4), 12);
        long began = clock.getCurrentThreadCpuTime();
        for (int i = 0; i < 20; i++) yard.best(ground(-2, 4), 12);
        double each = (clock.getCurrentThreadCpuTime() - began) / 20e6;
        assertTrue(each < 20, "took " + each + " ms");
        System.out.println("PAPER search ms " + each);
    }
}
