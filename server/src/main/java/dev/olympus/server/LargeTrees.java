package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;

/**
 * The large trees that one feller has made out on this trip. Each look round begins with nothing, and its first part can show the trunk of an oak and none of
 * its limbs. At the lodge r6-n51a somebody with 24 logs left an oak to others, took it for a small one a look later, and came home after 6,158 ticks.
 * Unit tested.
 */
final class LargeTrees {
    /** One for each column, because the lowest log in view changes with the place somebody looks from. No trip comes by so many. */
    private final Set<Long> feet = new HashSet<>();
    private static final int MOST = 256;

    /** @param limbs whether this look has shown limbs of it, @return whether this look or an earlier one has */
    boolean large(BlockPos foot, boolean limbs) {
        long column = BlockPos.asLong(foot.getX(), 0, foot.getZ());
        if (limbs && feet.size() < MOST) feet.add(column);
        return limbs || feet.contains(column);
    }
}
