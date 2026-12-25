package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The crew takes its own dirt columns down from the top, or the last blocks would hang in the air. In a ceiling that rule
 * holds everything up: the top fills a cell of the plan, its neighbours are finished, and from the floor the column hides
 * its own top. Once builders have looked for it in vain, the highest block that somebody does see goes first, and then the
 * top shows from below. Pure.
 */
final class HiddenTops {
    /** Two builders, or one of them twice. A single miss may be the builder's own place. */
    static final int LOOKS = 2;

    private final Map<BlockPos, Integer> missed = new HashMap<>();

    /** A builder found no place that shows this block. {@code standing} is every temporary block of the site. */
    void missed(BlockPos pos, Set<BlockPos> standing) {
        missed.keySet().retainAll(standing);
        missed.merge(pos.immutable(), 1, Integer::sum);
    }

    boolean hidden(BlockPos pos) { return missed.getOrDefault(pos, 0) >= LOOKS; }

    /**
     * Whether another block of the same column goes before this one. So there is one block at a time in each column, and one
     * builder. Goes up what stands on this block.
     * @param shut whether finished blocks close every side of a block but the one below. Nobody needs to look for that one.
     */
    boolean waits(BlockPos pos, Set<BlockPos> standing, Predicate<BlockPos> shut) {
        if (standing.contains(pos.below()) && (hidden(pos) || shut.test(pos))) return true;
        for (var up = pos.above(); standing.contains(up); up = up.above()) if (!hidden(up) && !shut.test(up)) return true;
        return false;
    }

    /** This block is gone. True when the one above it was hidden, which is worth a new look now. */
    boolean uncovered(BlockPos pos) {
        missed.remove(pos);
        return missed.remove(pos.above()) != null;
    }
}
