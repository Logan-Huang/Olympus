package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OldCellsTest {
    /** The lodge of 1,240 cells with 25 builders, which the numbers come from. */
    private static OldCells lodge() { return house(1_240, 25); }

    private static OldCells house(int size, int builders) {
        var cells = new OldCells(size);
        cells.crew(builders);
        return cells;
    }

    /** The most cells of this house that count as the last ones. */
    private static int late(int size, int builders) { return (int) IntStream.rangeClosed(1, size).filter(house(size, builders)::late).count(); }

    @Test void theLastCellsGoByTheCrewAndByTheHouse() {
        assertEquals(300, late(1_240, 25));
        assertEquals(35, late(142, 25), "a cottage is not nearly done before its first block");
        assertEquals(60, late(1_240, 5), "as many for each of them");
        assertEquals(300, late(20_000, 25));
        assertEquals(556, late(2_227, 100));
        var cells = house(1_240, 25);
        cells.crew(3);
        assertTrue(cells.late(300), "most of them have gone home");
        // The same for how long a cell stays open before somebody is called: 600, 300 and 100 ticks.
        var cottage = house(142, 25);
        cottage.open(3, 1_000);
        assertTrue(called(cottage, List.of(3), 9, 36, 1_500).isEmpty());
        assertEquals(List.of(3), called(cottage, List.of(3), 9, 35, 1_301));
        assertTrue(called(cottage, List.of(3), 9, 12, 1_150).isEmpty());
        assertEquals(List.of(3), called(cottage, List.of(3), 9, 11, 1_101));
    }

    /** Cells in one row, each a block from the next number, with as many behind each as its number. */
    private static List<Integer> called(OldCells cells, List<Integer> open, int hands, int left, int now) { return called(cells, open, Set.of(), hands, left, now); }

    private static List<Integer> called(OldCells cells, List<Integer> open, Set<Integer> closing, int hands, int left, int now) {
        int[] rows = IntStream.range(0, 20).toArray();
        return cells.called(open, closing, hands, left, rows, (a, b) -> Math.abs(a - b), now);
    }

    @Test void theOldestComeFirstAndOnlyAFew() {
        var cells = lodge();
        for (int t = 0; t < 10; t++) cells.open(t, 6_300 - 10 * t);
        cells.open(15, 7_000);
        var all = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 15, 19);
        assertTrue(called(cells, all, 25, 900, 6_700).isEmpty(), "none of them for 600 ticks");
        assertEquals(List.of(9, 8, 7, 6, 5, 4, 3, 2), called(cells, all, 25, 900, 7_200));
        assertEquals(List.of(9), called(cells, all, 2, 900, 7_200), "one at least");
        assertEquals(List.of(1, 0), called(cells, List.of(0, 1, 15), 25, 900, 7_200), "only those that are open now");
    }

    @Test void aCellKeepsItsTimeWhileItIsClosed() {
        var cells = lodge();
        cells.open(0, 0);
        cells.open(0, 500);
        assertEquals(List.of(0), called(cells, List.of(0, 1), 9, 900, 700));
    }

    /** Cells that cannot be reached at the moment would keep the few places for good. */
    @Test void whatNobodyGetsAtLeavesItsPlaceToTheNextOne() {
        var cells = lodge();
        cells.open(0, 100);
        cells.open(1, 200);
        cells.missed(0, 1_000);
        assertEquals(List.of(1), called(cells, List.of(0, 1), 3, 900, 1_050));
        assertFalse(cells.calls(0, 1, 14, 900, 1_050));
        assertEquals(List.of(0), called(cells, List.of(0, 1), 3, 900, 1_100));
    }

    @Test void nobodyGoesRoundTheHouseForOne() {
        var cells = lodge();
        cells.open(0, 1_000);
        assertTrue(cells.calls(0, 13, 14, 900, 1_700));
        assertFalse(cells.calls(0, 30, 14, 900, 5_000), "however old it is");
        assertFalse(cells.calls(0, Double.NaN, 14, 900, 1_700), "no known way");
        assertFalse(cells.calls(1, 0, 14, 900, 1_700), "never open");
    }

    @Test void aRowThatOthersWaitForGoesBeforeThem() { assertTrue(OldCells.WEIGHT < CellWeight.HEAVY); }

    @Test void theFewerCellsAreLeftTheSoonerOneIsCalled() {
        var cells = lodge();
        cells.open(3, 1_000);
        assertTrue(called(cells, List.of(3), 9, 301, 1_500).isEmpty());
        assertEquals(List.of(3), called(cells, List.of(3), 9, 300, 1_301));
        assertTrue(called(cells, List.of(3), 9, 101, 1_150).isEmpty());
        assertEquals(List.of(3), called(cells, List.of(3), 9, 100, 1_101));
    }

    /** The last three boards of a lodge lay in one row, and the first of them was open for 795 ticks. */
    @Test void amongTheLastTheLongestRowGoesFirst() {
        var cells = lodge();
        cells.open(2, 100);
        cells.open(9, 700);
        assertEquals(List.of(2, 9), called(cells, List.of(2, 9), 25, 900, 1_400), "the oldest one as long as there is much to do");
        assertEquals(List.of(9), called(cells, List.of(2, 9), 3, 200, 1_400));
    }

    /** Six stairs of one eave are one way, not six. */
    @Test void neighboursAreForTheSameBuilder() {
        var cells = lodge();
        for (int t = 12; t < 18; t++) cells.open(t, 100);
        cells.open(4, 100);
        assertEquals(List.of(17, 15, 13), called(cells, List.of(4, 12, 13, 14, 15, 16, 17), 9, 200, 1_000));
        assertEquals(List.of(17, 15, 13, 4), called(cells, List.of(4, 12, 13, 14, 15, 16, 17), 25, 200, 1_000));
    }

    @Test void aCallIsForTheNearestOneOnlyForAWhile() {
        var cells = lodge();
        cells.open(5, 100);
        called(cells, List.of(5), 9, 900, 1_000);
        assertFalse(cells.reserved(5, 1_000), "with much left whoever comes takes it");
        called(cells, List.of(5), 9, 200, 1_000);
        called(cells, List.of(5), 9, 200, 1_160);
        assertTrue(cells.reserved(5, 1_199));
        assertFalse(cells.reserved(5, 1_200), "called again meanwhile, and the time stays");
        cells.missed(5, 1_100);
        assertFalse(cells.reserved(5, 1_150), "it had no way to lay it");
    }

    @Test void onlyTheLastCellsAreWorthAWayRoundTheHouse() {
        var cells = lodge();
        cells.open(0, 1_000);
        assertFalse(cells.calls(0, 30, 14, 301, 1_700));
        assertTrue(cells.calls(0, 30, 14, 300, 1_700));
        assertFalse(cells.calls(0, Double.NaN, 14, 50, 1_700), "no known way");
    }

    @Test void nobodySetsOutEmptyHandedForAWhile() {
        var cells = lodge();
        assertTrue(cells.kept(5, 7_000));
        assertTrue(cells.kept(5, 7_599));
        assertFalse(cells.kept(5, 7_600), "whoever has the piece never came");
        assertTrue(cells.kept(6, 7_600));
    }

    /** With seven open and ten builders the share of each was a single piece. */
    @Test void oneBringsThePiecesForAWholeRow() {
        assertEquals(1, lodge().load(1, 7, 301));
        assertEquals(7, lodge().load(1, 7, 300));
        assertEquals(8, lodge().load(3, 30, 120), "one load, and the next one brings the others");
        assertEquals(12, lodge().load(12, 30, 120));
        assertEquals(1, lodge().load(1, 0, 20), "a spare one");
    }

    /** The boards of the eaves closed in five logs below them. */
    @Test void whatIsAboutToBeCoveredIsCalledAtOnceAndTheOneAboveWaitsAWhile() {
        var cells = lodge();
        cells.open(7, 5_000);
        cells.open(1, 1_000);
        assertTrue(cells.closing(7, 5_010));
        assertEquals(List.of(7), called(cells, List.of(1, 7), Set.of(7), 3, 900, 5_010), "before an older one");
        assertTrue(cells.closing(7, 5_209));
        assertFalse(cells.closing(7, 5_210), "nobody has come");
        assertFalse(cells.closing(7, 9_000), "and it does not begin again");
    }
}
