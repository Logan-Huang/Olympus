package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

/** A room of nine by thirteen places on a floor one step above the ground, three high, with a doorway in both long walls. */
class ShutHouseTest {
    private static final Cell NORTH = new Cell(7, 1, 0), SOUTH = new Cell(7, 1, 10), FEET = new Cell(5, 1, 3);
    private static final int HOUSE = 600;

    private static final class Site implements SchematicRoute.Ground {
        final Set<Cell> laid = new HashSet<>(), earth = new HashSet<>(), unseen = new HashSet<>();

        Site() {
            for (int x = 0; x < 15; x++) for (int z = 0; z < 11; z++) for (int y = 0; y < 5; y++) {
                boolean wall = x == 0 || z == 0 || x == 14 || z == 10, doorway = x == 7 && (z == 0 || z == 10) && (y == 1 || y == 2);
                if (y == 0 || y == 4 || wall && !doorway) laid.add(new Cell(x, y, z));
            }
        }

        /** Earth before a doorway, so many blocks high from the ground on and three deep. */
        Site bank(int high, int... rows) {
            for (int z : rows) for (int x = -2; x < 17; x++) for (int y = 0; y < high; y++) for (int far = 1; far <= 3; far++)
                earth.add(new Cell(x, y, z == 0 ? -far : 10 + far));
            return this;
        }

        private boolean solid(Cell c) { return c.y() < 0 || laid.contains(c) || earth.contains(c); }
        @Override public boolean known(Cell c) { return !unseen.contains(c); }
        @Override public boolean clear(Cell c) { return known(c) && !solid(c); }
        @Override public double stand(Cell c) {
            var below = c.offset(0, -1, 0);
            return clear(c) && clear(c.offset(0, 1, 0)) && known(below) && solid(below) ? c.y() : Double.NaN;
        }
        SitePocket.Room room(int most) { return SitePocket.room(this, FEET, FEET.y(), most); }
        ShutHouse.Mouth mouth(boolean walls) { return ShutHouse.mouth(this, room(HOUSE), earth::contains, c -> walls && c.y() > 0 && laid.contains(c)); }
    }

    @Test
    void aHouseWithEarthBeforeBothDoorwaysIsShutWhateverItsSize() {
        var site = new Site().bank(4, 0, 10);
        assertTrue(site.room(SitePocket.ROOM).open(), "More places than a hole has, and the look ends there");
        var house = site.room(HOUSE);
        assertFalse(house.open());
        assertEquals(117 + 2, house.cells().size(), "The room and the two doorways");
        assertEquals(new ShutHouse.Mouth(NORTH, 2, false), site.mouth(false), "The nearer doorway, two blocks at body height");
    }

    @Test
    void theSizeOfTheHouseIsThatOfItsPlan() {
        assertEquals(SitePits.HOUSE, SitePits.places(9, 11, 7), "a cottage and the ground before it");
        assertTrue(SitePits.places(19, 34, 9) > 3 * 17 * 32, "three floors of the first design, and one of them has 544 places already");
        assertEquals(SitePits.LARGE, SitePits.places(512, 512, 384));
        // 17 by 62 places on one level, about as many as two floors of that house, with walls on all sides.
        SchematicRoute.Ground hall = new SchematicRoute.Ground() {
            @Override public boolean known(Cell c) { return true; }
            @Override public boolean clear(Cell c) { return c.x() > 0 && c.z() > 0 && c.x() < 18 && c.z() < 63 && c.y() > 0; }
            @Override public double stand(Cell c) { return c.y() == 1 && clear(c) ? 1 : Double.NaN; }
        };
        assertTrue(SitePocket.room(hall, FEET, 1, SitePits.HOUSE).open(), "with the old number it was open ground");
        assertFalse(SitePocket.room(hall, FEET, 1, SitePits.places(19, 34, 9)).open());
    }

    @Test
    void theOpeningWithTheLeastBeforeIt() {
        var site = new Site().bank(4, 0, 10);
        // Only one block above the threshold. The lintel leaves no room to step up onto it.
        site.earth.removeIf(c -> c.z() > 10 && c.y() > 1);
        assertFalse(site.room(HOUSE).open());
        assertEquals(new ShutHouse.Mouth(SOUTH, 1, false), site.mouth(false));
    }

    @Test
    void oneOpenWayIsEnough() {
        assertTrue(new Site().bank(4, 0).room(HOUSE).open());
        var unseen = new Site().bank(4, 0, 10);
        unseen.earth.removeIf(c -> c.z() > 10);
        for (int y = -3; y < 5; y++) unseen.unseen.add(new Cell(7, y, 11));
        assertTrue(unseen.room(HOUSE).open(), "Nobody has looked there yet. That comes first");
    }

    @Test
    void withoutAnOpeningTheWallGoesOutWhereTheYardIsInView() {
        var site = new Site();
        for (var doorway : new Cell[]{NORTH, SOUTH}) for (int y = 1; y <= 2; y++) site.laid.add(new Cell(doorway.x(), y, doorway.z()));
        assertFalse(site.room(HOUSE).open());
        assertNull(site.mouth(false), "With a mate outside the walls stay whole");
        var mouth = site.mouth(true);
        assertEquals(2, mouth.digs());
        assertTrue(mouth.wall());
        for (int x = -2; x < 17; x++) for (int z = -2; z < 13; z++) for (int y = -4; y < 6; y++)
            if (x < 0 || z < 0 || x > 14 || z > 10) site.unseen.add(new Cell(x, y, z));
        assertNull(site.mouth(true), "Nobody knows what is behind it");
    }

    @Test
    void rockThatNobodyMayDigIsNoWay() {
        var site = new Site().bank(4, 0, 10);
        assertNull(ShutHouse.mouth(site, site.room(HOUSE), c -> false, c -> false));
    }
}
