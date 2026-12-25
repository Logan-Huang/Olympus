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
}
