package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * Ground of the plot that somebody found no footing for. The whole crew knows it and digs elsewhere first. On a steep slope six of a crew stood under the
 * same wall at the same moment, each of them looking for a place to climb to cells side by side, and by tick 6,000 looks like that had taken 13,400
 * ticks. At a lodge they take some 4,000. A player who does not get at a cell takes another one, and comes back when the ground beside it has gone. Pure.
 */
final class HighGround {
    /** Ticks for which a cell rests, and for which it does when only somebody stands at the foot of the climb. */
    static final int REST = 400, SOON = 100;
    /** Looks for a climb to one block: one from here, and one from another side. */
    static final int LOOKS = 2;
    /** Cells around a missed one that rest with it, and cells around a cut for which there is a new reason to try. */
    private static final int BESIDE = 1, FREED = 2;
    /** Cells remembered, for some forty misses that lie apart. */
    private static final int MOST = 1024;

    private final Map<Long, Integer> until = new HashMap<>();

    /** No more than 27 cells written down. */
    void missed(BlockPos pos, int now, int rest) {
        if (until.size() >= MOST) until.values().removeIf(tick -> tick <= now);
        if (until.size() >= MOST) return;
        for (var cell : BlockPos.betweenClosed(pos.offset(-BESIDE, -BESIDE, -BESIDE), pos.offset(BESIDE, BESIDE, BESIDE))) until.merge(cell.asLong(), now + rest, Math::max);
    }

    boolean rests(BlockPos pos, int now) { return !until.isEmpty() && until.getOrDefault(pos.asLong(), 0) > now; }

    /** A block has gone here. 125 cells at most. */
    void cut(BlockPos pos) {
        if (until.isEmpty()) return;
        for (var cell : BlockPos.betweenClosed(pos.offset(-FREED, -FREED, -FREED), pos.offset(FREED, FREED, FREED))) until.remove(cell.asLong());
    }
}
