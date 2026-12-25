package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * The steps that a crew put up out in the field, outside the margin of its house, when it can no longer get at them. A house
 * with all its 1,240 blocks was open for 2,900 ticks more for two such steps of earth, 15 and 16 blocks away, and the whole
 * crew went there in turn. Pure.
 */
final class FieldSteps {
    /** How often the crew looks for a way to the same step, whoever of them. */
    static final int TRIES = 3;
    /** Ticks that a house which has all its blocks waits for steps out there and nothing else. */
    static final int PATIENCE = 600;

    private final Map<BlockPos, Integer> tries = new HashMap<>();
    private final Set<BlockPos> left = new HashSet<>();
    private int fewest, since = -1;

    /** Nobody has found a way to this step. Whether it is ground from now on. */
    boolean missed(BlockPos step) { return tries.merge(step.immutable(), 1, Integer::sum) >= TRIES; }

    /**
     * Whether the house is done all the same. One step less starts the time anew.
     * @param near what is still to do at the house itself, @param far the steps out in the field
     */
    boolean over(int now, int near, int far) {
        if (near > 0 || far == 0) {
            since = -1;
            return false;
        }
        if (since < 0 || far < fewest) since = now;
        fewest = far;
        return now - since >= PATIENCE;
    }

    void leave(BlockPos step) {
        tries.remove(step);
        left.add(step.immutable());
    }

    /** Whether nobody of the crew goes there any more. */
    boolean left(BlockPos step) { return left.contains(step); }
}
