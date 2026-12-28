package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class RowCountTest {
    /** The lodge of the 26th: all of its cells went through one tick, once in two seconds. */
    @Test void aLodgeTakesFiveTicksAndEachCellIsLookedAtOnce() {
        var count = new RowCount(0);
        var seen = new ArrayList<Integer>();
        int ticks = 0;
        for (int before = 0; !count.goOn(1_240, seen::add); before = seen.size()) {
            assertTrue(seen.size() - before <= RowCount.LOOKED);
            ticks++;
        }
        assertEquals(5, ticks);
        assertEquals(IntStream.range(0, 1_240).boxed().toList(), seen);
    }

    @Test void nobodyReadsAHalfFinishedCount() {
        var count = new RowCount(0);
        assertFalse(count.goOn(400, k -> count.keep("oak_planks", k, k == 3)));
        assertThrows(IllegalStateException.class, count::open);
        assertThrows(IllegalStateException.class, count::begins);
        assertFalse(count.goOn(400, k -> count.keep("oak_log", k, false)));
        assertThrows(IllegalStateException.class, count::open);
        assertTrue(count.goOn(400, k -> fail("nothing is left to look at")));
        assertEquals(RowCount.LOOKED, count.open().get("oak_planks").size());
        assertEquals(400 - RowCount.LOOKED, count.open().get("oak_log").size());
        assertEquals(List.of(3), count.begins().get("oak_planks"));
    }

    @Test void itBeginsAtTheFirstOpenCellAndEndsWithoutAny() {
        var count = new RowCount(1_238);
        var seen = new ArrayList<Integer>();
        assertFalse(count.goOn(1_240, seen::add));
        assertEquals(List.of(1_238, 1_239), seen);
        assertTrue(count.goOn(1_240, seen::add));
        assertTrue(count.open().isEmpty());
        assertTrue(new RowCount(5).goOn(5, k -> fail("all is laid")));
    }

    /** A base of 56,000 cells with every one of them open is not gone over to the end. */
    @Test void itKeepsNoMoreThanEnough() {
        var count = new RowCount(0);
        int ticks = 0;
        while (!count.goOn(56_000, k -> count.keep("stone", k, false))) ticks++;
        assertEquals(RowCount.KEPT, count.open().get("stone").size());
        assertEquals(RowCount.KEPT / RowCount.LOOKED, ticks);
    }

    /** The cell to stand in for a long row is kept until the next count has seen it again. */
    @Test void aLargeBaseIsCountedAnewWhenTheLastCountIsWhole() {
        assertEquals(ScarceFirst.AGAIN, RowCount.again(1_240));
        assertEquals(81, RowCount.again(20_000));
    }
}
