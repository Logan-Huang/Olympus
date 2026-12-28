package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RowHoldTest {
    private static Set<RowHold.Cell> row(int from, int to, int y, int z) {
        var out = new HashSet<RowHold.Cell>();
        for (int x = from; x <= to; x++) out.add(new RowHold.Cell(x, y, z));
        return out;
    }

    @Test void theBoardsForTheRidgeStayWithWhoeverHasThem() {
        var ridge = row(0, 41, 11, 4);
        assertEquals(42, RowHold.inRows(ridge));
        // 32 boards in one pack, and nobody gets one of them.
        assertEquals(32, RowHold.keeps(32, 42, 0));
        assertEquals(32, RowHold.keeps(32, 42, RowHold.STILL));
    }

    @Test void aMateWithBoardsOfItsOwnBeginsAtTheOtherEnd() {
        // Both keep what they have, and the two together have enough for all of it.
        assertEquals(32, RowHold.keeps(32, 42, 10));
        assertEquals(12, RowHold.keeps(12, 42, 150));
        // The first one has laid thirty. What it has left over beyond the row may go.
        assertEquals(12, RowHold.keeps(20, 12, 5));
    }

    @Test void nobodySitsOnTheBoards() {
        assertEquals(0, RowHold.keeps(32, 42, RowHold.STILL + 1));
        // Three pieces pay for no climb, and neither do three cells.
        assertEquals(0, RowHold.keeps(3, 42, 0));
        assertEquals(0, RowHold.keeps(32, 3, 0));
    }

    @Test void singleCellsHereAndThereAreNoRow() {
        var open = new HashSet<RowHold.Cell>();
        for (int k = 0; k < 10; k++) open.add(new RowHold.Cell(2 * k, 3, 0));
        // Three in a line, and four over each other.
        open.addAll(row(30, 32, 3, 5));
        for (int y = 0; y < 4; y++) open.add(new RowHold.Cell(50, y, 5));
        assertEquals(0, RowHold.inRows(open));
        for (int z = 6; z <= 8; z++) open.add(new RowHold.Cell(50, 0, z));
        assertEquals(4, RowHold.inRows(open));
    }

    @Test void whoeverClimbsSoonKeepsTheEarthForIt() {
        var left = Map.of("spruce_planks", 42, "spruce_door", 3, "dirt", 90);
        assertTrue(RowHold.climbs(Map.of("spruce_planks", 12, "dirt", 12), left));
        for (var held : List.of(Map.of("dirt", 64), Map.of("spruce_door", 3, "dirt", 12), Map.of("spruce_planks", 2), Map.of("stone_bricks", 40))) assertFalse(RowHold.climbs(held, left), held.toString());
        // The kind is all laid but for two, and somebody else has those.
        assertFalse(RowHold.climbs(Map.of("spruce_planks", 12), Map.of("spruce_planks", 2)));
    }
}
