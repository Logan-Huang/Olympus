package dev.olympus.server;

import dev.olympus.server.EnchantPlan.Offset;
import dev.olympus.server.EnchantPlan.Piece;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class EnchantPlanTest {
    @Test void fifteenShelvesFillTheOuterRingAndKeepTheEntrance() {
        var shelves = EnchantPlan.shelves(15);
        assertEquals(15, shelves.size());
        assertEquals(15, new HashSet<>(shelves).size());
        for (var shelf : shelves) {
            assertEquals(2, shelf.ring(), shelf.toString());
            assertNotEquals(EnchantPlan.ENTRANCE, shelf);
            // Vanilla needs the cell halfway to the table clear: always the empty inner ring, never the table.
            var gap = EnchantPlan.between(shelf);
            assertEquals(1, gap.ring(), shelf.toString());
        }
        // More than fifteen is never planned: vanilla counts no more.
        assertEquals(15, EnchantPlan.shelves(40).size());
        assertEquals(List.of(), EnchantPlan.shelves(0));
        assertThrows(IllegalArgumentException.class, () -> EnchantPlan.shelves(-1));
    }

    @Test void halfwayCellsTruncateLikeVanilla() {
        assertEquals(Offset.of(1, 0), EnchantPlan.between(Offset.of(2, 1)));
        assertEquals(Offset.of(-1, 0), EnchantPlan.between(Offset.of(-2, -1)));
        assertEquals(Offset.of(1, 1), EnchantPlan.between(Offset.of(2, 2)));
        assertEquals(Offset.of(0, -1), EnchantPlan.between(Offset.of(0, -2)));
    }

    @Test void fewShelvesGoAtTheBackAndCornersComeFirst() {
        var four = EnchantPlan.shelves(4);
        for (var shelf : four) assertEquals(2, shelf.forward(), shelf.toString());
        // Corners before their neighbours: a ray to a corner's floor passes the seam between them.
        var all = EnchantPlan.shelves(15);
        int corners = 0;
        for (int i = 0; i < 4; i++) if (all.get(i).corner()) corners++;
        assertEquals(4, corners);
        assertTrue(four.getFirst().corner());
        assertFalse(four.getLast().corner());
    }

    @Test void theLocalFrameTurnsWithTheWorker() {
        // Facing south (+z): forward 2 is z + 2 and the right-hand side is west (-x).
        var back = Offset.of(0, 2);
        assertEquals(0, back.dx(0, 1));
        assertEquals(2, back.dz(0, 1));
        var right = Offset.of(1, 0);
        assertEquals(-1, right.dx(0, 1));
        assertEquals(0, right.dz(0, 1));
        // Facing north (-z): right is east (+x).
        assertEquals(1, right.dx(0, -1));
        assertEquals(0, right.dz(0, -1));
        // Facing east (+x): right is south (+z).
        assertEquals(0, right.dx(1, 0));
        assertEquals(1, right.dz(1, 0));
        // Every site cell maps to a distinct world cell in each heading.
        for (int[] heading : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            var cells = new HashSet<List<Integer>>();
            for (var cell : EnchantPlan.site()) cells.add(List.of(cell.dx(heading[0], heading[1]), cell.dz(heading[0], heading[1])));
            assertEquals(25, cells.size());
        }
        assertEquals(Offset.of(0, 0), EnchantPlan.site().getFirst());
    }

    @Test void theBestAffordableOfferIsChosen() {
        int[] costs = {8, 19, 30};
        int[] clues = {12, 5, 20};
        assertEquals(2, EnchantPlan.choose(costs, clues, 30, 3));
        assertEquals(1, EnchantPlan.choose(costs, clues, 29, 3));
        assertEquals(1, EnchantPlan.choose(costs, clues, 30, 2));
        assertEquals(0, EnchantPlan.choose(costs, clues, 8, 1));
        assertEquals(-1, EnchantPlan.choose(costs, clues, 7, 3));
        assertEquals(-1, EnchantPlan.choose(costs, clues, 30, 0));
        // Without bookshelves the costs are low, but the slot still needs its level and lapis.
        assertEquals(0, EnchantPlan.choose(new int[]{1, 2, 3}, clues, 1, 3));
        assertEquals(2, EnchantPlan.choose(new int[]{1, 2, 3}, clues, 3, 3));
        // A slot without a clue or a cost is not on offer.
        assertEquals(0, EnchantPlan.choose(costs, new int[]{12, -1, -1}, 30, 3));
        assertEquals(-1, EnchantPlan.choose(new int[]{0, 0, 0}, new int[]{-1, -1, -1}, 30, 3));
    }

    @Test void aShortfallSaysWhatIsMissing() {
        int[] costs = {8, 19, 30};
        int[] clues = {12, 5, 20};
        assertEquals("", EnchantPlan.shortfall(costs, clues, 30, 3));
        assertEquals("need 8 experience levels for the cheapest offer, have 5. Levels come from mining ore, smelting and fighting",
                EnchantPlan.shortfall(costs, clues, 5, 3));
        assertEquals("need 1 lapis lazuli, have 0", EnchantPlan.shortfall(costs, clues, 30, 0));
        assertEquals("the table offers nothing for this piece", EnchantPlan.shortfall(new int[3], new int[]{-1, -1, -1}, 30, 3));
    }

    @Test void theMostValuablePlainPieceIsEnchanted() {
        assertTrue(EnchantPlan.rank("diamond_sword") > EnchantPlan.rank("diamond_pickaxe"));
        assertTrue(EnchantPlan.rank("diamond_pickaxe") > EnchantPlan.rank("iron_sword"));
        assertTrue(EnchantPlan.rank("iron_chestplate") > EnchantPlan.rank("bow"));
        assertTrue(EnchantPlan.rank("bow") > EnchantPlan.rank("stone_sword"));
        assertEquals(-1, EnchantPlan.rank("fishing_rod"));
        assertEquals(-1, EnchantPlan.rank("book"));
        assertEquals(-1, EnchantPlan.rank("diamond"));
        var best = EnchantPlan.best(List.of(new Piece(0, "stone_sword", false), new Piece(38, "iron_chestplate", true),
                new Piece(3, "iron_pickaxe", false)));
        assertEquals(3, best.slot());
        assertEquals(38, EnchantPlan.best(List.of(new Piece(0, "stone_sword", false), new Piece(38, "iron_chestplate", true))).slot());
        // A tie prefers the piece in the pack, which needs no undressing.
        assertEquals(5, EnchantPlan.best(List.of(new Piece(38, "iron_chestplate", true), new Piece(5, "iron_chestplate", false))).slot());
        assertEquals(2, EnchantPlan.best(List.of(new Piece(2, "iron_sword", false), new Piece(7, "iron_sword", false))).slot());
        assertNull(EnchantPlan.best(List.of(new Piece(1, "shears", false))));
        assertNull(EnchantPlan.best(List.of()));
    }

    @Test void theTableShortfallNamesEachMaterial() {
        assertEquals("", EnchantPlan.tableShortfall(2, 4, 1, 0, 0, 0));
        assertEquals("", EnchantPlan.tableShortfall(2, 4, 0, 0, 3, 1));
        assertEquals("", EnchantPlan.tableShortfall(2, 4, 0, 3, 0, 1));
        assertEquals("need 1 more diamond and 4 more obsidian for an enchanting table", EnchantPlan.tableShortfall(1, 0, 1, 0, 0, 0));
        assertEquals("need 2 diamonds for an enchanting table", EnchantPlan.tableShortfall(0, 4, 1, 0, 0, 0));
        assertEquals("need a book, or leather and three paper or sugar cane for an enchanting table",
                EnchantPlan.tableShortfall(2, 4, 0, 0, 2, 0));
        assertEquals("need a book, or leather for one for an enchanting table", EnchantPlan.tableShortfall(2, 4, 0, 3, 0, 0));
        assertEquals("need a book, or three paper or sugar cane for one for an enchanting table",
                EnchantPlan.tableShortfall(2, 4, 0, 1, 2, 1));
    }
}
