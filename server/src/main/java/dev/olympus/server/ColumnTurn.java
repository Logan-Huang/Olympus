package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Whoever has just taken down the top of a temporary column goes on with the next block, which is at hand from there. At the end of a
 * lodge of the 25th somebody else claimed each next block from farther off and had to walk for it, 45 ticks a block, while the
 * last door waited for the column. A short turn only: whoever goes away or cannot reach it leaves it to the others. Pure.
 */
final class ColumnTurn<W> {
    /** Ticks in which only this builder takes the next block. */
    static final int TURN = 40;

    private record Turn<W>(W who, int until) { }
    /** One for each builder at most. */
    private final Map<BlockPos, Turn<W>> next = new HashMap<>();

    /** This builder has taken down this block. The one below it is next, as long as a temporary one stands there. */
    void took(W who, BlockPos pos, Predicate<BlockPos> stands, int now) {
        next.values().removeIf(turn -> turn.who == who || turn.until <= now);
        if (stands.test(pos.below())) next.put(pos.below(), new Turn<>(who, now + TURN));
    }

    /** Whether somebody other than this one is about to take this block. */
    boolean others(W who, BlockPos pos, int now) {
        var turn = next.get(pos);
        return turn != null && turn.who != who && turn.until > now;
    }
}
