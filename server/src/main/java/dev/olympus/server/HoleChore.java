package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * When a hole that nobody blew open is worth somebody's time. In sixteen runs of the owner's case 84 of 101 trips out of town for earth
 * came back without any, and most of them were for a single block. What a creeper tore open, and the ground under a building that is
 * being repaired, get as much time as before.
 */
final class HoleChore {
    /** So few cells are filled out of the pack or not at all. */
    static final int SMALL = 6;
    /** Ticks without a block set, a cell found, a drop picked up or a step nearer, after which the job ends. */
    static final int STILL = 300;
    /** Footings tried for one cell. None of 65 cells was filled from the fourth or a later one, and 22 were given up there. */
    static final int FOOTINGS = 3;
    private static final int BELOW = 4;
    private static final long REST = 600, LONG = 12_000;

    private HoleChore() {}

    /** Under the ground, with the hole up at daylight. The way there leads through a cave or a mine. */
    static boolean below(int feet, boolean daylight, int surface) { return !daylight && feet < surface - BELOW; }

    /** Whether what is carried closes every cell. A pure count, and only over a small hole. */
    static boolean enough(Map<BlockPos, String> cells, Map<String, Integer> spendable) {
        if (cells.size() > SMALL) return false;
        var left = new HashMap<>(spendable);
        // The visible ground is choosy. What lies under it takes whatever remains.
        for (boolean tops : new boolean[]{true, false}) for (var cell : cells.entrySet()) {
            if (cells.containsKey(cell.getKey().above()) == tops) continue;
            var item = CraterMaterials.choose(cell.getValue(), tops, false, true, left, 0, true);
            if (item == null) return false;
            left.merge(item, -1, Integer::sum);
        }
        return true;
    }

    /** Ticks until a hole that could not be filled is on offer again. What stopped two in a row will stop the third as well. */
    static long rest(int failures, boolean again) {
        long wait = REST << Math.min(failures, 5);
        return again ? Math.max(LONG, wait) : wait;
    }
}
