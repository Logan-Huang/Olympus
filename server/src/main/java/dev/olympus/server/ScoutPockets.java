package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.Arrays;

/** Dry compass-leg origins for one empty timber search. Never part of its return trail. */
final class ScoutPockets {
    private final BlockPos[] recent = new BlockPos[8];
    private int next, best, revisits;

    int start(BlockPos feet, int farthest) {
        // As for a finished leg, three blocks count. Regaining the same
        // ground on every uphill half of a loop does not count again.
        if (farthest >= best + 3) {
            best = farthest;
            Arrays.fill(recent, null);
        }
        boolean seen = false;
        for (var prior : recent) {
            if (prior != null && HoleWatch.Detours.samePatch(prior, feet)) {
                seen = true;
                break;
            }
        }
        recent[next] = feet.immutable();
        next = (next + 1) % recent.length;
        revisits = seen ? revisits + 1 : 0;
        // Allow one full reversal before asking for the normal lateral retries.
        return Math.max(0, revisits - 2);
    }
}
