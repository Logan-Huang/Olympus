package dev.olympus.server;

import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.function.IntPredicate;

/**
 * Which cell opens when nothing but the order of the crew itself keeps the rest of a house from being laid. At a lodge of the 26th a post waited for
 * the brick below it and that brick for the post, for which it had lent its cell to a temporary block. One of the two rules had held when
 * the bricks were short and the other when they had come. Fourteen of 1,240 blocks were missing for good, with all their pieces in the packs.
 * Whatever two rules wait for each other, one of them gives way here. What a block hangs on, and where somebody stands, are no such rules.
 *
 * <p>Nothing of this is saved. A house that stands still after a restart does so for as long once more and then goes on. Pure.
 */
final class Standoff {
    private Standoff() {}

    /** What holds a cell, for the log as well. */
    enum Rule {
        /** A temporary block for a neighbour stands in it, or stood. */ LENT,
        /** The cell under it is open. */ BELOW,
        /** The ground under the floor beside it is open. */ GROUND,
        /** It would close the way to a temporary block. */ FACE,
        /** Too many courses over the lowest open one. */ HIGH,
        /** It closes a room or belongs in a finished one, and everything else stands. */ CLOSING
    }

    /** A cell that a rule alone holds, with a piece for it at the site. @param rank its place in the order of the plan */
    record Held(int target, int height, int rank, Rule rule) {}

    /** Ticks in which nothing has got on before a rule gives way, the same while somebody may still see to it, and ticks between two cells. */
    static final int AFTER = 200, LONG = 1_200, AGAIN = 40;

    /** Cells that count as taken with nobody at them and not kept for anybody. A mistake in the books, and nobody looks at such a cell again. */
    static int[] ownerless(BitSet taken, BitSet held, IntPredicate kept) {
        return taken.stream().filter(t -> !held.get(t) && !kept.test(t)).toArray();
    }

    /**
     * The lowest of them, or null while the crew may still get on by itself.
     * @param gap  ticks since the last block was laid and the last cell of ground cleared
     * @param open whether there is ground to clear, a free cell or a builder with a block to see to. One that fails at the same block again
     *             and again must not keep the others waiting for ever, so that only makes it take longer
     */
    static Held next(Collection<Held> held, int gap, boolean open) {
        return held.stream().filter(cell -> gap >= (open || cell.rule == Rule.CLOSING ? LONG : AFTER))
                .min(Comparator.comparing((Held cell) -> cell.rule == Rule.CLOSING).thenComparingInt(Held::height).thenComparingInt(Held::rank)).orElse(null);
    }
}
