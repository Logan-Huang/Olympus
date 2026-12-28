package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class BeamRunTest {
    /** A beam at y nine between two posts. The builder stands on the western one, on a pillar beside it or on the ground. */
    private static final class Roof implements StationPlan.Site {
        final Map<String, Integer> open = new HashMap<>();
        final Set<String> solid = new HashSet<>(), blocked = new HashSet<>(), later = new HashSet<>();
        final Map<String, Double> ways = new HashMap<>();
        int sides = 1 << 4 | 1 << 5, look = -1, stock = 64;
        boolean waits, slabs;

        static String key(int x, int y, int z) { return x + " " + y + " " + z; }
        Roof beam(int logs) {
            solid.add(key(0, 9, 0));
            solid.add(key(logs + 1, 9, 0));
            for (int x = 1; x <= logs; x++) open.put(key(x, 9, 0), 100 + x);
            ways.put(key(0, 10, 0), 40.0);
            return this;
        }
        BeamRun.Run best() { return BeamRun.best(this, new BeamRun.Row() {
            @Override public boolean free(int x, int y, int z) { return !solid.contains(key(x, y, z)) && !blocked.contains(key(x, y, z)); }
            @Override public boolean whole(int t) { return !slabs; }
        }, new int[]{-3, 7, -3}, new int[]{9, 12, 3}); }

        @Override public int open(int x, int y, int z) { return later.contains(key(x, y, z)) ? -1 : follows(x, y, z); }
        @Override public int follows(int x, int y, int z) { return open.getOrDefault(key(x, y, z), -1); }
        @Override public boolean waits(int t) { return waits; }
        @Override public int sides(int t) { return sides; }
        @Override public int look(int t) { return look; }
        @Override public int item(int t) { return 0; }
        @Override public int stock(int item) { return stock; }
        @Override public boolean solid(int x, int y, int z) { return solid.contains(key(x, y, z)); }
        @Override public double way(int x, int y, int z) { return ways.getOrDefault(key(x, y, z), -1.0); }
        @Override public int climb(int x, int y, int z) { return 0; }
        @Override public boolean room(int x, int y, int z) { return true; }
        @Override public boolean taken(int x, int z) { return false; }
    }

    @Test void oneWalkLaysTheWholeBeamAlsoWhatLiesOutsideOfTheBox() {
        var run = new Roof().beam(20).best();
        assertEquals(20, run.cells().length);
        assertEquals(101, run.cells()[0]);
        assertEquals(120, run.cells()[19]);
        assertEquals(new SchematicRoute.Cell(0, 10, 0), run.feet());
        assertEquals(1, run.dx());
        assertEquals(0, run.dz());
        // Four logs from a pillar take 200 ticks and more, with the way there and down again.
        assertTrue(run.rate() > 3 * 4.0 / 200, "rate " + run.rate());
    }

    @Test void nobodyWalksFartherThanThePackLasts() {
        var roof = new Roof().beam(20);
        roof.stock = 7;
        assertEquals(7, roof.best().cells().length);
        roof.stock = 3;
        assertNull(roof.best());
    }

    /** The longest rows go first, and fewer blocks hang on the end of one than on its beginning. */
    @Test void whatHangsOnTheBeginningGoesInWithIt() {
        var roof = new Roof().beam(9);
        for (int x = 2; x <= 9; x++) roof.later.add(Roof.key(x, 9, 0));
        assertEquals(9, roof.best().cells().length);
        roof.later.add(Roof.key(1, 9, 0));
        assertNull(roof.best());
    }

    @Test void itEndsWhereSomethingStandsInTheWayOfTheBody() {
        var roof = new Roof().beam(20);
        roof.blocked.add(Roof.key(8, 11, 0));
        assertEquals(7, roof.best().cells().length);
    }

    @Test void aRowThatTheFaceBehindDoesNotTurnTheRightWayIsLeftToTheOthers() {
        var roof = new Roof().beam(20);
        // Upright logs take their state from below and above.
        roof.sides = 3;
        assertNull(roof.best());
        roof.sides = StationPlan.ALL;
        assertNotNull(roof.best());
        roof.look = 2;
        assertNull(roof.best());
        roof.look = -1;
        roof.waits = true;
        assertNull(roof.best());
    }

    @Test void withoutAWayUpThereIsNoRow() {
        var roof = new Roof().beam(20);
        roof.ways.clear();
        assertNull(roof.best());
    }

    @Test void slabsAreLaidFromBesideThem() {
        var roof = new Roof().beam(20);
        roof.slabs = true;
        assertNull(roof.best());
    }
}
