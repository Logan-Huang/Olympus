package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KilnSidesTest {
    private static final Cell OVEN = new Cell(0, 64, 0), FRONT = new Cell(1, 63, 0);

    private static List<Cell> ways(Cell from, Set<Cell> taken) { return List.copyOf(KilnSides.around(OVEN, FRONT, from, taken::contains)); }

    @Test void theSpotWhereSomebodyStoodComesFirst() {
        assertEquals(FRONT, ways(new Cell(-9, 63, 0), Set.of()).getFirst());
        assertEquals(KilnSides.TRIES, ways(new Cell(-9, 63, 0), Set.of()).size());
    }

    @Test void aMateOnItSendsTheWorkerToTheNextSide() {
        var ways = ways(new Cell(9, 63, 2), Set.of(FRONT));
        assertEquals(new Cell(1, 63, 1), ways.getFirst());
        assertFalse(ways.contains(FRONT));
        assertFalse(ways.contains(new Cell(2, 63, 0)), "The mate stands between this one and the furnace");
    }

    @Test void aClosedSideIsNotTried() {
        // Furnaces on three sides and at the corners, open to the west.
        var taken = Set.of(FRONT, new Cell(0, 63, 1), new Cell(0, 63, -1), new Cell(1, 63, 1), new Cell(1, 63, -1));
        var ways = ways(new Cell(9, 63, 0), taken);
        assertTrue(ways.stream().allMatch(way -> way.x() < 0), ways.toString());
        assertTrue(ways.contains(new Cell(-1, 63, 0)));
    }

    @Test void theKnownWayEndsAtTheFurnaceOrOnTheRimOfTheSite() {
        var corner = new Cell(-20, 60, -20);
        assertEquals(new Cell(1, 63, 0), KilnSides.rim(FRONT, corner, 16, 16, 6).getFirst());
        // Further out than anybody has looked. From the rim the navigator goes on.
        var rim = KilnSides.rim(new Cell(12, 63, -40), corner, 16, 16, 6);
        assertEquals(new Cell(1, 63, -26), rim.getFirst());
        assertEquals(Set.of(60, 61, 62, 63, 64, 65), Set.copyOf(rim.stream().map(Cell::y).toList()));
    }

    @Test void theHouseMayStandInBetween() {
        var corner = new Cell(0, 60, 0);
        // In front of it with the furnace behind it, on either side, and from within.
        assertTrue(KilnSides.across(new Cell(20, 60, -5), new Cell(3, 60, 18), corner, 24, 15));
        assertTrue(KilnSides.across(new Cell(-4, 60, 7), new Cell(30, 60, 7), corner, 24, 15));
        assertTrue(KilnSides.across(new Cell(7, 61, 11), new Cell(7, 60, 18), corner, 24, 15));
        assertTrue(KilnSides.across(new Cell(7, 61, 11), new Cell(7, 61, 11), corner, 24, 15));
        // Along the back wall, and past the corner.
        assertFalse(KilnSides.across(new Cell(20, 60, 15), new Cell(3, 60, 18), corner, 24, 15));
        assertFalse(KilnSides.across(new Cell(-3, 60, 13), new Cell(3, 60, 18), corner, 24, 15));
        assertFalse(KilnSides.across(new Cell(-3, 60, -5), new Cell(-3, 60, 18), corner, 24, 15));
    }

    @Test void everySideIsAsHighAsTheOldSpot() {
        assertTrue(ways(new Cell(4, 70, 4), Set.of()).stream().allMatch(way -> way.y() == 63));
    }
}
