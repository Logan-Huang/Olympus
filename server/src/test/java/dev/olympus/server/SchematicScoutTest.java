package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class SchematicScoutTest {
    private static final Cell MIN = new Cell(-6, -2, -6), MAX = new Cell(10, 4, 10);

    /** A closed room five by five on level ground, its floor one step up, with one doorway to the north. */
    private static boolean wall(Cell c) {
        boolean inside = c.x() >= 0 && c.x() < 5 && c.z() >= 0 && c.z() < 5;
        if (!inside || c.y() < 0 || c.y() > 3) return false;
        return c.y() == 0 || c.y() == 3 || (c.x() % 4 == 0 || c.z() % 4 == 0) && (c.x() != 2 || c.z() != 0);
    }

    private static final class Site implements SchematicRoute.Ground, SchematicScout.Drawing {
        final Predicate<Cell> seen;
        final Set<Cell> changed = new HashSet<>();
        boolean shut;

        Site(Predicate<Cell> seen) { this.seen = seen; }

        private boolean full(Cell c) { return c.y() < 0 || wall(c) || changed.contains(c) || door(c) || door(c.offset(0, -1, 0)); }
        /** Like the plan, which gives only the lower half a cell of its own. */
        @Override public boolean door(Cell c) { return shut && c.x() == 2 && c.z() == 0 && c.y() == 1; }
        @Override public boolean gate(Cell c) { return false; }
        @Override public boolean seen(Cell c) { return seen.test(c); }
        @Override public boolean solid(Cell c) { return wall(c); }
        @Override public boolean within(Cell c) { return c.x() >= 0 && c.x() < 5 && c.z() >= 0 && c.z() < 5 && c.y() >= 0 && c.y() < 4; }
        @Override public boolean clear(Cell c) { return seen(c) && !full(c); }
        @Override public boolean floor(Cell c) { return seen(c.offset(0, -1, 0)) && full(c.offset(0, -1, 0)); }
        @Override public double stand(Cell c) { return clear(c) && clear(c.offset(0, 1, 0)) && floor(c) ? c.y() : Double.NaN; }
    }

    private static List<SchematicRoute.Step> way(Site site, Cell from, Cell to) {
        return SchematicRoute.find(new SchematicScout(site, site, 0), from, to, MIN, MAX, 2500);
    }

    @Test void findsTheDoorOnTheFarSideAndStopsWhereNobodyHasLooked() {
        // Only the south of the site has been seen, where the crew stands.
        var site = new Site(c -> c.z() >= 5);
        var room = new Cell(2, 1, 2);
        var way = way(site, new Cell(2, 0, 9), room);
        assertEquals(room, way.getLast().feet());
        assertTrue(way.stream().anyMatch(s -> s.feet().equals(new Cell(2, 1, 0))), "through the doorway");
        var sure = SchematicScout.sure(site, way);
        assertTrue(sure.size() > 1);
        assertEquals(5, sure.getLast().feet().z());
        assertTrue(sure.getLast().feet().x() < 0 || sure.getLast().feet().x() > 4, "past the corner, not against the wall");
        assertEquals(List.of(), SchematicRoute.find(site, new Cell(2, 0, 9), room, MIN, MAX, 2500));
    }

    /** After a restart the crew knows what is on its receipt, and what it sees from where it stands. */
    @Test void goesOnFromTheCornerWithTheWallsKnown() {
        var site = new Site(c -> c.z() >= 5 || c.x() < 0 || c.z() < 0 || wall(c));
        var room = new Cell(1, 1, 3);
        for (var from : List.of(new Cell(2, 0, 9), new Cell(-1, 0, -1), new Cell(1, 0, 5))) {
            var way = way(site, from, room);
            assertFalse(way.isEmpty(), "from " + from);
            assertEquals(new Cell(2, 0, -1), SchematicScout.sure(site, way).getLast().feet(), "from " + from);
        }
    }

    @Test void aClosedDoorIsAWayIn() {
        var site = new Site(c -> c.z() >= 5 || c.x() < 0 || c.z() < 0 || wall(c) || c.x() == 2 && c.z() == 0);
        site.shut = true;
        var way = way(site, new Cell(2, 0, 9), new Cell(1, 1, 3));
        var sure = SchematicScout.sure(site, way);
        assertEquals(new Cell(2, 0, -1), sure.getLast().feet());
        assertEquals(null, SchematicScout.behindDoor(site, way));
        assertEquals(new Cell(2, 1, 1), SchematicScout.behindDoor(site, way(site, sure.getLast().feet(), new Cell(1, 1, 3))));
    }

    @Test void whatHasBeenSeenCountsMoreThanTheDrawing() {
        var site = new Site(c -> true);
        site.changed.add(new Cell(2, 1, 0));
        site.changed.add(new Cell(2, 2, 0));
        assertTrue(way(site, new Cell(2, 0, 9), new Cell(2, 1, 2)).isEmpty(), "somebody has walled up the door");
    }

    @Test void aKnownWayIsSureToTheEnd() {
        var site = new Site(c -> true);
        var way = way(site, new Cell(2, 0, 9), new Cell(2, 1, 2));
        assertEquals(way, SchematicScout.sure(site, way));
        assertFalse(way.isEmpty());
        assertEquals(List.of(), SchematicScout.sure(site, List.of()));
    }
}
