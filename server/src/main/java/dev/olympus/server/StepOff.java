package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.function.Predicate;

/**
 * Whether somebody who stands in a cell that is still due gets out of it. At a solid part of 1,711 blocks two builders stood on the outer edge, nine blocks up, and mates
 * laid the step beside one of them and the block over the head of the other. The open side counted as a way out for both. So the last four blocks waited 4,600 ticks for two people
 * who could not leave. Two who stand side by side do not count on each other's cell either. At most 28 cells for one body. Pure, unit tested.
 */
final class StepOff {
    /** Nobody steps down farther than this. */
    private static final int DROP = 4;

    private StepOff() {}

    /** @param free a body fits through this cell, @param taken a mate stands there, @param climbs it stands on a pillar of its own and comes down the way it went up */
    static boolean open(Predicate<BlockPos> free, Predicate<BlockPos> taken, BlockPos feet, boolean climbs) {
        var head = feet.above();
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = head.relative(side);
            if (!free.test(next) || !climbs && taken.test(next)) continue;
            if (!free.test(next.below())) {
                // One up, and that takes room over both heads.
                if (free.test(head.above()) && free.test(next.above())) return true;
                continue;
            }
            if (climbs) return true;
            for (int down = 2; down <= 2 + DROP; down++) if (!free.test(next.below(down))) return true;
        }
        return false;
    }
}
