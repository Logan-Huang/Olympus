package dev.olympus.server;

import java.util.HashSet;
import java.util.Set;

/**
 * The pillars one builder has put up for one block to cut. From the top such a block may still not show, a finger's
 * breadth past an edge, although the look from below said so. Without a memory the builder comes down, picks the same
 * column again, and goes on like that for ever while the crew waits for the block. Pure.
 */
final class CutPillars<C> {
    /** So many places are tried for one block before somebody else gets it. */
    static final int PLACES = 3;
    /** Ticks one builder may hold a block to cut, whatever goes wrong on the way. */
    static final int HOLD = 1200;

    private C block;
    private final Set<C> blind = new HashSet<>();

    /** The builder is about to climb for this block. */
    void climb(C block) {
        if (block.equals(this.block)) return;
        this.block = block;
        blind.clear();
    }

    /** Whether the block did not show from this top before. */
    boolean blind(C block, C top) { return block.equals(this.block) && blind.contains(top); }

    /**
     * The builder stands on this top and has no way to the block from it.
     *
     * @return whether to come down and look for another place, or false to leave the block to somebody else
     */
    boolean again(C block, C top) {
        // A pillar from other work. Nothing was tried for this block yet.
        if (!block.equals(this.block)) return true;
        blind.add(top);
        return blind.size() < PLACES;
    }
}
