package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SiteBackTest {
    private static final Cell FROM = new Cell(0, 0, 0), TO = new Cell(7, 5, 5);

    /** Flat ground at y = 0 with a solid house on it, eight long, six wide and five high. */
    private static final class Yard implements SchematicRoute.Ground {
        final Set<Cell> solid = new HashSet<>(), gone = new HashSet<>(), unseen = new HashSet<>();
        Yard() { for (int x = 0; x < 8; x++) for (int z = 0; z < 6; z++) for (int y = 0; y < 5; y++) solid.add(new Cell(x, y, z)); }
        boolean solid(Cell c) { return solid.contains(c) || c.y() < 0 && !gone.contains(new Cell(c.x(), 0, c.z())); }
        @Override public double stand(Cell feet) {
            return known(feet) && solid(feet.offset(0, -1, 0)) && clear(feet) && clear(feet.offset(0, 1, 0)) ? feet.y() : Double.NaN;
        }
        @Override public boolean clear(Cell cell) { return known(cell) && !solid(cell); }
        @Override public boolean known(Cell cell) { return !unseen.contains(cell); }
        boolean there(int x, int y, int z) { return SiteBack.there(this, new Cell(x, y, z), y, FROM, TO, 6); }
    }

    @Test void behindTheHouseIsBackAsWell() {
        var yard = new Yard();
        assertTrue(yard.there(3, 0, -5));
        assertTrue(yard.there(3, 0, 10));
        assertTrue(yard.there(-1, 0, 2));
        assertFalse(yard.there(3, 0, -7), "still on the way");
    }

    @Test void theOtherBankIsNotTheSite() {
        var yard = new Yard();
        for (int x = -10; x < 20; x++) for (int z = -4; z <= -3; z++) yard.gone.add(new Cell(x, 0, z));
        assertFalse(yard.there(3, 0, -5));
        assertTrue(yard.there(3, 0, -2));
        // One plank over it is enough.
        yard.solid.add(new Cell(5, -1, -4));
        yard.solid.add(new Cell(5, -1, -3));
        assertTrue(yard.there(3, 0, -5));
    }

    @Test void nobodyIsBackUpOnTheWallOrInAHole() {
        var yard = new Yard();
        assertFalse(yard.there(3, 5, 0));
        for (int[] side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) for (int y = 0; y < 3; y++) yard.solid.add(new Cell(3 + side[0], y, -4 + side[1]));
        assertFalse(yard.there(3, 0, -4));
    }

    @Test void groundThatNobodyHasSeenIsNoWay() {
        var yard = new Yard();
        for (int x = -10; x < 20; x++) for (int y = -1; y < 4; y++) yard.unseen.add(new Cell(x, y, -3));
        assertFalse(yard.there(3, 0, -5));
    }
}
