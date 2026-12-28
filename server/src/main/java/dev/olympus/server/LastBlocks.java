package dev.olympus.server;

/**
 * How a crew waits when only a few blocks are left. In the middle of the work a block that nobody can get at rests for a
 * minute or two, because there is plenty of other work. At the end the same pause keeps the whole crew standing round one
 * stair. Pure: the site hands in how much is left.
 */
final class LastBlocks {
    private LastBlocks() {}

    /** So few open blocks, or two for each builder, are the end of the work. */
    static final int FEW = 32;
    /** Ticks at most that a block or a way rests then. Somebody who has just walked past it needs about that long. */
    static final int REST = 100;
    /** Ticks between two looks of the whole idle crew at everything that was put off. */
    static final int AGAIN = 60;

    static boolean few(int left, int crew) { return left <= Math.max(FEW, 2 * crew); }

    /** Ticks a cell, a footing or a way rests that would get this many in the middle of the work. */
    static int rest(int ticks, boolean few) { return few ? Math.min(ticks, REST) : ticks; }

    /**
     * Whether another miss of the same block counts. Many looks in a row at the end say no more than one: the count decides
     * whether the wall may go on over the gap, and that would close it.
     */
    static boolean counts(int now, int last, boolean few) { return !few || last == 0 || now - last >= 2 * REST; }

    /** Ticks between two looks of an idle builder at what it could keep ready for. */
    static final int LOOK = 40;

    /** With so few other blocks open, whoever has the last door does nothing but wait for them. */
    static final int DOOR = 3;
    /** Blocks from its frame, either way, that one waits with a door. */
    static final int BESIDE = 4;
    /** What a place counts for from which one still has to walk round before the door goes in: four blocks more, squared. */
    static final double TURN = 16;

    /**
     * Whether a door goes into its frame from there without another step. It faces the way its builder looks. Not from right before the opening, where the
     * others still go in and out.
     * @param out blocks from the frame on the side it is hung from, @param along blocks along the wall
     */
    static boolean hangs(int out, int along) { return out >= 2 && along != 0 && Math.abs(along) < out; }

    /** Blocks above its feet that a builder still reaches. */
    private static final int HANDS = 4;
    /** Ticks at most that somebody stays up for the same block. */
    static final int UP = 400;

    /**
     * Whether somebody who keeps ready for a block does that up on the house. At the end of a lodge of the 26th two builders stood on the roof with the last boards
     * for it and went down into the yard to keep ready there, 150 ticks each. From the yard nobody reaches a roof, and the way up again took them 186 and 223.
     * @param feet height of the builder, @param cell height of the block, both over the lowest layer
     */
    static boolean staysUp(int feet, int cell) { return cell > 1 + HANDS && feet + HANDS >= cell; }

    /**
     * Whether the walk to keep ready for a block ends before its time. A block that was open when the walk began, and that the builder found no place for from there,
     * is no news on the way. At a lodge of the 26th one set out for the last stair but one eleven times in 200 ticks and broke off after a step each time.
     * @param gone laid, or a mate is at it
     */
    static boolean turnsBack(boolean gone, boolean wasOpen, boolean open) { return gone || open && !wasOpen; }

    /**
     * Whether somebody without work gets one of several doors out of the pack of a mate. At a lodge of the 26th one had all three, went from frame to frame with them and
     * hung the last one 283 ticks after the last log. With one for each they stand ready at three frames.
     * @param open doors that are still due, @param hands builders with one or on the way to one
     */
    static boolean sharesDoors(int open, int hands) { return hands > 0 && open > hands; }

    /**
     * For which of the next blocks this builder keeps ready. First everybody gets the one that nobody else has a piece for, such as the
     * last door. Then the others go in the order of the work to the nearest with a piece, and nobody gets a second one. Everybody comes to
     * the same answer that way, and nothing has to be agreed. Few blocks times the crew, twice. -1 for none.
     * @param far for each block the distance of each idle builder, endless for one without a piece in the pack
     */
    static int next(int own, double[][] far) {
        var given = new java.util.BitSet();
        for (boolean only : new boolean[]{true, false}) for (int block = 0; block < far.length; block++) {
            int nearest = -1, holders = 0;
            for (int who = 0; who < far[block].length; who++) {
                if (far[block][who] == Double.POSITIVE_INFINITY) continue;
                holders++;
                if (!given.get(who) && (nearest < 0 || far[block][who] < far[block][nearest])) nearest = who;
            }
            if (nearest < 0 || only && holders > 1) continue;
            if (nearest == own) return block;
            given.set(nearest);
        }
        return -1;
    }
}
