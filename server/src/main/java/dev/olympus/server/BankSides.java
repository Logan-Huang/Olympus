package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * Trees on a bank that one side has kept somebody from. The slope up to it may be on the other side, so from there the tree counts once more.
 * After a second miss it is given up like any other, see {@link GivenUpTrees}.
 */
final class BankSides {
    /** So far apart two places are two sides of a bank. */
    static final int APART = 5;

    private final Map<BlockPos, BlockPos> tried = new HashMap<>();

    /** Whether this was the first try at that trunk. The place it was made from is remembered then. */
    boolean first(BlockPos trunk, BlockPos feet) { return tried.putIfAbsent(trunk.atY(0), feet.immutable()) == null; }

    /** Whether somebody here would only see again what kept them from it. */
    boolean same(BlockPos trunk, BlockPos feet) {
        var from = tried.get(trunk.atY(0));
        return from != null && Math.max(Math.abs(from.getX() - feet.getX()), Math.abs(from.getZ() - feet.getZ())) < APART;
    }
}
