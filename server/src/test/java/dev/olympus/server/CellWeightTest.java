package dev.olympus.server;

import java.util.BitSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CellWeightTest {
    private static BitSet done(int... cells) {
        var done = new BitSet();
        for (int t : cells) done.set(t);
        return done;
    }

    /** 0 carries three logs one after the other with two boards on each of them. 10 carries four bricks. */
    private static final int[][] EAVE = {{}, {0}, {1}, {2}, {1}, {1}, {2}, {2}, {3}, {3}, {}, {10}, {11}, {12}, {13}};
    private static final int[] ORDER = IntStream.range(0, EAVE.length).toArray();

    @Test void theLogUnderHalfTheRoofComesBeforeTheColumn() {
        var weight = new CellWeight(ORDER, EAVE);
        assertEquals(4 + 3, weight.of(0, done()), "three logs and a board one after the other, nine in all");
        assertEquals(4 + 1, weight.of(10, done()));
        assertEquals(0, weight.of(9, done()), "nothing waits for the last board");
    }

    @Test void whatStandsWaitsForNobody() {
        var weight = new CellWeight(ORDER, EAVE);
        assertEquals(0, weight.of(0, done(1)), "its log is there, and so nothing hangs on it any more");
        assertEquals(2 + 1, weight.of(2, done(0, 1, 6, 7)));
    }

    @Test void theLongestWayCounts() {
        // 3 waits for 0 and for 2, and 2 for 1, and 1 for 0. The order of the plan is not the number of the cell.
        assertEquals(3 + 1, new CellWeight(new int[]{0, 1, 2, 3}, new int[][]{{}, {0}, {1}, {0, 2}}).of(0, done()));
        assertEquals(1 + 1, new CellWeight(new int[]{1, 0}, new int[][]{{1}, {0}}).of(1, done()));
        assertEquals(0, new CellWeight(new int[]{1, 0}, new int[][]{{1}, {0}}).of(0, done()), "nothing goes round");
    }

    @Test void whatIsOpenCountsForAllCellsAtOnce() {
        var into = new int[EAVE.length];
        new CellWeight(ORDER, EAVE).rows(done(), into, 0, EAVE.length);
        assertArrayEquals(CellChain.lengths(ORDER, EAVE), into, "with nothing laid it is the number of the plan");
        // The third log has gone in from the other side. Then only the two others with their boards still wait.
        new CellWeight(ORDER, EAVE).rows(done(3, 8, 9, 12), into, 0, EAVE.length);
        assertEquals(3, into[0]);
        assertEquals(0, into[3], "what stands");
        assertEquals(1, into[10]);
        assertEquals(1, into[13]);
    }

    /** A large base is counted over some ticks. The numbers are the same in the end. */
    @Test void aCountInPartsComesToTheSame() {
        var whole = new int[EAVE.length];
        new CellWeight(ORDER, EAVE).rows(done(3, 8), whole, 0, EAVE.length);
        for (int most = 1; most <= EAVE.length; most++) {
            var weight = new CellWeight(ORDER, EAVE);
            var into = CellChain.lengths(ORDER, EAVE);
            int from = 0, parts = 0;
            for (; from < EAVE.length; parts++) from = weight.rows(done(3, 8), into, from, most);
            assertEquals(EAVE.length, from);
            assertEquals(Math.ceilDiv(EAVE.length, most), parts);
            assertArrayEquals(whole, into, most + " at a time");
        }
    }

    @Test void theLookIsBounded() {
        int n = 1000;
        var waits = new int[n][];
        for (int t = 0; t < n; t++) waits[t] = t == 0 ? new int[0] : new int[]{0};
        assertEquals(1 + CellWeight.MOST / CellWeight.BESIDE, new CellWeight(IntStream.range(0, n).toArray(), waits).of(0, done()));
    }

    @Test void onlyWhenFewCellsAreFree() {
        assertTrue(CellWeight.tight(10, 23, false));
        assertFalse(CellWeight.tight(35, 23, false));
        assertFalse(CellWeight.tight(0, 23, true));
        // Tick 9,200 of the lodge of the 26th: ten logs open, seven builders left, 23 blocks to go.
        assertTrue(CellWeight.tight(10, 7, true));
        assertFalse(CellWeight.tight(10, 7, false));
        assertTrue(CellWeight.pull(12) > 40, "across the whole site");
        assertEquals(CellWeight.pull(CellWeight.POINTS), CellWeight.pull(60));
    }

    @Test void aHolderKeepsWhatItIsLaying() {
        assertEquals(1, CellWeight.spare(1, 0), "one with other work gives the only one");
        assertEquals(0, CellWeight.spare(1, 1));
        assertEquals(15, CellWeight.spare(21, 6));
        assertEquals(3, CellWeight.spare(7, 7), "a long row of its own gives half, as before");
    }
}
