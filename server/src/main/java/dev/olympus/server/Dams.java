package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.UUID;

/**
 * Stones the crew has laid against running water underground, and what they know of them. They are nobody's building. One that shuts a stair may come out again
 * once the water has had time to drain off, unless somebody has looked behind it and found it still there.
 */
final class Dams {
    /** Stones that are remembered, ticks until one may be looked behind, and ticks for which a dam belongs to whoever is at it. */
    static final int KEPT = 512, DRAINED = 600, TURN = 200;

    private static final class Stone {
        boolean water, tight;
        int laid, until;
        UUID by;
    }

    private final LinkedHashMap<BlockPos, Stone> stones = new LinkedHashMap<>();

    /**
     * Whether water alone runs through this open cell, as far as can be seen. Asked before a stone goes in, for the stone hides what is behind it. Looks at the
     * cell and the 26 round it.
     */
    static boolean water(ServerPlayer p, BlockPos pos) {
        var state = p.level().getBlockState(pos);
        return state.is(Blocks.WATER) && (seen(p, pos, 0.5) || seen(p, pos, 0.04) || seen(p, pos, state.getFluidState().getHeight(p.level(), pos) - 0.03))
                && LavaWatch.visible(p, pos, 1) == null;
    }

    private static boolean seen(ServerPlayer p, BlockPos pos, double height) {
        return Sight.hits(Sight.ray(p, Vec3.atBottomCenterOf(pos).add(0, height, 0), Sight.RANGE, ClipContext.Fluid.ANY), pos);
    }

    /** @param water see {@link #water}, from before the stone was laid. One against lava, or against nobody knows what, never comes out for a way */
    void laid(BlockPos pos, boolean water, int now) {
        var stone = new Stone();
        stone.water = water;
        stone.laid = now;
        for (var other : stones.entrySet()) stone.tight |= other.getValue().tight && same(other.getKey(), pos);
        stones.remove(pos);
        stones.putLast(pos.immutable(), stone);
        if (stones.size() > KEPT) stones.pollFirstEntry();
    }

    /** Whoever is walled in may open it at once, with a look behind it: known to hold back water, and nobody has found it still there. */
    boolean runs(BlockPos pos) {
        var stone = stones.get(pos);
        return stone != null && stone.water && !stone.tight;
    }

    boolean has(BlockPos pos) { return stones.containsKey(pos); }

    /** The water still stands behind it. */
    boolean tight(BlockPos pos) {
        var stone = stones.get(pos);
        return stone != null && stone.tight;
    }

    boolean opens(BlockPos pos, UUID who, int now) {
        var stone = stones.get(pos);
        return stone != null && stone.water && !stone.tight && now - stone.laid >= DRAINED && (stone.by == null || stone.by.equals(who) || now >= stone.until);
    }

    /** From now on this dam is theirs alone. */
    void opening(BlockPos pos, UUID who, int now) {
        for (var at : stones.entrySet()) if (same(at.getKey(), pos)) {
            at.getValue().by = who;
            at.getValue().until = now + TURN;
        }
    }

    /** Water has shown. Nobody looks behind any stone of this dam again. */
    void holds(BlockPos pos) { for (var at : stones.entrySet()) if (same(at.getKey(), pos)) at.getValue().tight = true; }

    /** Water has shown behind this one stone. Whoever has walled themselves in all round still may try the next. */
    void leaks(BlockPos pos) {
        var stone = stones.get(pos);
        if (stone != null) stone.tight = true;
    }

    void gone(BlockPos pos) { stones.remove(pos); }

    /** Two stones this near each other hold back the same water. */
    private static boolean same(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) <= 2 && Math.abs(a.getY() - b.getY()) <= 2 && Math.abs(a.getZ() - b.getZ()) <= 2;
    }
}
