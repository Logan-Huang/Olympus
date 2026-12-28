package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StairRunTest {
    private static final BlockPos HERE = new BlockPos(0, 20, 0);

    /** As a miner notes them: the next tread is the last one. */
    private static List<BlockPos> way(BlockPos... next) {
        var way = new ArrayList<BlockPos>();
        for (var at : next) way.addFirst(at);
        return way;
    }

    @Test void twoTreadsStraightAheadAreARun() {
        assertTrue(StairRun.straight(way(new BlockPos(0, 21, 1), new BlockPos(0, 22, 2)), HERE));
        assertTrue(StairRun.straight(way(new BlockPos(-1, 21, 0), new BlockPos(-2, 21, 0)), HERE));
        assertTrue(StairRun.straight(way(new BlockPos(0, 20, 1), new BlockPos(0, 21, 2)), HERE));
    }

    @Test void aBendAGapAndTheLastTreadAreNot() {
        assertFalse(StairRun.straight(way(new BlockPos(0, 21, 1), new BlockPos(1, 22, 1)), HERE));
        assertFalse(StairRun.straight(way(new BlockPos(0, 21, 1), new BlockPos(0, 23, 2)), HERE));
        assertFalse(StairRun.straight(way(new BlockPos(0, 22, 2), new BlockPos(0, 23, 3)), HERE));
        assertFalse(StairRun.straight(way(new BlockPos(0, 21, 1)), HERE));
        // Down again somewhere on the way out, and back where it came from.
        assertFalse(StairRun.straight(way(new BlockPos(0, 19, 1), new BlockPos(0, 18, 2)), HERE));
        assertFalse(StairRun.straight(way(new BlockPos(0, 21, 1), new BlockPos(0, 22, 0)), HERE));
    }

    @Test void aLongLevelTunnelIsRunAndNotClimbed() {
        var way = new ArrayList<BlockPos>();
        for (int z = 9; z >= 1; z--) way.add(new BlockPos(0, 20, z));
        assertFalse(StairRun.straight(way, HERE));
        way.set(way.size() - 4, new BlockPos(0, 21, 4));
        assertTrue(StairRun.straight(way, HERE));
    }

    @Test void onlyTreadsThatWereReachedComeOff() {
        assertEquals(1, StairRun.reached(way(HERE, new BlockPos(0, 21, 1)), HERE));
        // A jump that came down one tread farther.
        assertEquals(2, StairRun.reached(way(new BlockPos(0, 20, -1), HERE, new BlockPos(0, 21, 1)), HERE));
        // From here the way out leads down for a while. Those treads are still ahead.
        assertEquals(1, StairRun.reached(way(HERE, new BlockPos(0, 19, 1), new BlockPos(0, 18, 2), new BlockPos(0, 19, 3)), HERE));
        assertEquals(0, StairRun.reached(way(new BlockPos(0, 19, 1), new BlockPos(0, 18, 2)), HERE));
        assertEquals(0, StairRun.reached(way(), HERE));
    }
}
