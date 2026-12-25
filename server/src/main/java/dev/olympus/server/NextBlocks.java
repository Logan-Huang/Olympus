package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * The blocks that could be laid at this moment, first ones first. Whoever brings something at once goes by this bill, and whoever
 * has something for it in the pack stays. The lodge of the 25th had 96 panes in front and no sand for a day's walk. They took
 * every place on the bill, so nobody saw the logs that the roof was waiting for, and forty of them went along to look for sand.
 */
final class NextBlocks {
    /** Blocks on the bill, and how many more of one kind than there are pieces of it at the site as long as another kind wants the place. */
    static final int MOST = 64, MORE = 16;

    private record Cell(int target, String item, int units) {}

    private final Map<String, Integer> here, bill = new HashMap<>();
    /** Whether a cell could be laid now. Costs a look at the world, so it is asked once for a cell and not after the bill is full. */
    private final IntPredicate open;
    private final List<Cell> rest = new ArrayList<>();
    private int blocks;

    /** @param here pieces at the site */
    NextBlocks(Map<String, Integer> here, IntPredicate open) {
        this.here = here;
        this.open = open;
    }

    /** The next cell in the order of the plan. */
    void offer(int target, String item, int units) {
        if (blocks >= MOST) return;
        var cell = new Cell(target, item, units);
        if (bill.getOrDefault(item, 0) < here.getOrDefault(item, 0) + MORE) take(cell);
        else rest.add(cell);
    }

    /** With nothing else in front the free places go to what was put aside, so that a house of logs still sends for sixty-four. */
    Map<String, Integer> bill() {
        for (var cell : rest) if (blocks < MOST) take(cell);
        rest.clear();
        return bill;
    }

    private void take(Cell cell) {
        if (!open.test(cell.target())) return;
        blocks++;
        bill.merge(cell.item(), cell.units(), Integer::sum);
    }
}
