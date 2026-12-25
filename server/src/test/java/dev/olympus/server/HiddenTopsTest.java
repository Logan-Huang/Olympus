package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class HiddenTopsTest {
    private static final BlockPos FOOT = new BlockPos(3, -59, 3);
    private static final Predicate<BlockPos> NONE = pos -> false;

    private static Set<BlockPos> column(int height) {
        var standing = new HashSet<BlockPos>();
        for (int y = 0; y < height; y++) standing.add(FOOT.above(y));
        return standing;
    }

    /** Takes the column down by the rule and returns the offsets in the order they went, or fails when nothing moves. */
    private static List<Integer> takeDown(Set<BlockPos> standing, Predicate<BlockPos> seen) {
        var tops = new HiddenTops();
        var order = new ArrayList<Integer>();
        for (int looks = 0; !standing.isEmpty(); looks++) {
            assertTrue(looks < 40, "Nobody gets on with " + standing);
            var next = standing.stream().filter(pos -> !tops.waits(pos, standing, NONE)).max((a, b) -> a.getY() - b.getY()).orElseThrow();
            if (!seen.test(next)) { tops.missed(next, standing); continue; }
            standing.remove(next);
            tops.uncovered(next);
            order.add(next.getY() - FOOT.getY());
        }
        return order;
    }

    @Test void aColumnComesDownFromTheTop() {
        assertEquals(List.of(3, 2, 1, 0), takeDown(column(4), pos -> true));
    }

    @Test void theBlockUnderATopThatNobodySeesGoesFirst() {
        var standing = column(4);
        // The top lies in the ceiling and shows only from below.
        assertEquals(List.of(2, 3, 1, 0), takeDown(standing, pos -> !pos.equals(FOOT.above(3)) || !standing.contains(pos.below())));
    }

    @Test void theHighestOneThatSomebodySeesGoesFirst() {
        var standing = column(5);
        assertEquals(List.of(2, 3, 4, 1, 0), takeDown(standing, pos -> pos.getY() < FOOT.getY() + 3 || !standing.contains(pos.below())));
    }

    @Test void oneMissChangesNothing() {
        var tops = new HiddenTops();
        var standing = column(3);
        tops.missed(FOOT.above(2), standing);
        assertFalse(tops.waits(FOOT.above(2), standing, NONE));
        assertTrue(tops.waits(FOOT.above(1), standing, NONE));
        tops.missed(FOOT.above(2), standing);
        assertTrue(tops.waits(FOOT.above(2), standing, NONE));
        assertFalse(tops.waits(FOOT.above(1), standing, NONE));
        assertTrue(tops.waits(FOOT, standing, NONE), "Not from the bottom as long as a higher one will do");
        assertTrue(tops.uncovered(FOOT.above(1)));
        assertFalse(tops.uncovered(FOOT.above(1)));
    }

    @Test void eachColumnHasOneBlockThatGoesNext() {
        var standing = column(5);
        for (int missed = 0; missed < 32; missed++) {
            var tops = new HiddenTops();
            for (int y = 0; y < 5; y++) if ((missed >> y & 1) != 0) for (int i = 0; i < HiddenTops.LOOKS; i++) tops.missed(FOOT.above(y), standing);
            assertEquals(1, standing.stream().filter(pos -> !tops.waits(pos, standing, NONE)).count(), "Missed " + Integer.toBinaryString(missed));
        }
    }

    @Test void nobodyLooksForATopThatIsShutInAllRound() {
        var tops = new HiddenTops();
        var standing = column(4);
        Predicate<BlockPos> shut = pos -> pos.equals(FOOT.above(3));
        assertTrue(tops.waits(FOOT.above(3), standing, shut));
        assertFalse(tops.waits(FOOT.above(2), standing, shut));
        assertTrue(tops.waits(FOOT.above(1), standing, shut));
        standing.remove(FOOT.above(2));
        assertFalse(tops.waits(FOOT.above(3), standing, shut), "From below it shows");
    }

    @Test void aNewColumnInTheSamePlaceStartsWithoutThePast() {
        var tops = new HiddenTops();
        for (int i = 0; i < HiddenTops.LOOKS; i++) tops.missed(FOOT.above(2), column(3));
        tops.missed(FOOT, column(1));
        assertFalse(tops.hidden(FOOT.above(2)));
    }
}
