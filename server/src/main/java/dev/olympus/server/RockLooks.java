package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Looks around for open rock that led to nothing, by one worker on one errand. The same ground shows the same thing a second later,
 * and a walk that ends does not make it a new search. Only stones do. Pure, unit tested.
 */
final class RockLooks {
    /** So far on the next look may show something else. */
    static final int APART = 16;
    /** Looks without rock, or walks from one place to the next, before another way is due. */
    static final int MOST = 2;
    private final List<BlockPos> bare = new ArrayList<>();
    private int walks;

    /** Nothing to be seen here. */
    void none(BlockPos at) { bare.add(at.immutable()); }

    /** On to another place, whether somebody got there or not. */
    void walked() { walks++; }

    /** Stones in the pack. There may be more where they come from. */
    void found() {
        bare.clear();
        walks = 0;
    }

    boolean worth(BlockPos at) { return bare.stream().noneMatch(old -> StonePit.flat(old, at) < APART); }

    boolean over() { return bare.size() >= MOST || walks >= MOST; }
}
