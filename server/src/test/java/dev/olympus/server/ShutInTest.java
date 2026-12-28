package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ShutInTest {
    private static final Cell MIN = new Cell(-6, -6, -6), MAX = new Cell(6, 6, 6), HERE = new Cell(0, 0, 0);

    /** Flat ground at y = 0, as far as somebody has seen it. */
    private static final class Field implements SchematicRoute.Ground {
        final Set<Cell> gone = new HashSet<>();
        int seen = 20;
        boolean solid(Cell c) { return c.y() < 0 && !gone.contains(c); }
        @Override public double stand(Cell feet) { return solid(feet.offset(0, -1, 0)) && known(feet) && clear(feet) ? feet.y() : Double.NaN; }
        @Override public boolean clear(Cell cell) { return known(cell) && !solid(cell); }
        @Override public boolean known(Cell cell) { return Math.abs(cell.x()) <= seen && Math.abs(cell.z()) <= seen; }
    }

    private static final SiteWays.House NONE = new SiteWays.House() {
        @Override public int top(int x, int z) { return Integer.MIN_VALUE; }
        @Override public boolean room(int x, int y, int z) { return false; }
    };

    private static SiteWays ways(Field field, Cell here) { return SiteWays.walking(field, NONE, here, here.y(), 0, MIN, MAX); }

    /** A dry trench round one column, deeper than anybody falls. */
    private static Field trench(int x0) {
        var field = new Field();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (x != 0 || z != 0) for (int y = -6; y < 0; y++) field.gone.add(new Cell(x0 + x, y, z));
        return field;
    }

    /** The open field is guarded here and by the resume test, and by no scene: there the old fault showed in one run of three. */
    @Test void inAnOpenFieldNobodyIsShutInOnTheFirstTicks() {
        var field = new Field();
        field.seen = 0;
        var shut = new ShutIn(8);
        for (int now = 40; now < 40 + SchematicSight.ROUND; now += 5) {
            assertTrue(ways(field, HERE).pocket(0, 0, 0, 8), "the look alone says so");
            shut.looked(ways(field, HERE), HERE, now);
            assertFalse(shut.sure());
        }
        field.seen = 20;
        shut.looked(ways(field, HERE), HERE, 40 + ShutIn.LOOK);
        assertFalse(shut.sure());
    }

    @Test void oneEarlyLookIsNotEnoughHoweverLongAgo() {
        var field = new Field();
        field.seen = 0;
        var shut = new ShutIn(8);
        shut.looked(ways(field, HERE), HERE, 40);
        // It has got other work and does not look round again.
        assertFalse(shut.sure());
        field.seen = 20;
        shut.looked(ways(field, HERE), HERE, 900);
        assertFalse(shut.sure());
        field.seen = 0;
        shut.looked(ways(field, HERE), HERE, 901);
        assertFalse(shut.sure(), "an open look in between starts it anew");
    }

    @Test void overADryTrenchTheSecondLookSettlesIt() {
        var shut = new ShutIn(8);
        var ways = ways(trench(0), HERE);
        shut.looked(ways, HERE, 40);
        shut.looked(ways, HERE, 39 + ShutIn.LOOK);
        assertFalse(shut.sure());
        shut.looked(ways, HERE, 40 + ShutIn.LOOK);
        assertTrue(shut.sure());
    }

    @Test void somewhereElseItBeginsAnew() {
        var shut = new ShutIn(8);
        shut.looked(ways(trench(0), HERE), HERE, 40);
        var there = new Cell(3, 0, 0);
        shut.looked(ways(trench(3), there), there, 40 + ShutIn.LOOK);
        assertFalse(shut.sure());
        shut.looked(ways(trench(3), there), there, 40 + 2 * ShutIn.LOOK);
        assertTrue(shut.sure());
    }
}
