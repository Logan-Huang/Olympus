package dev.olympus.server;

/**
 * How long somebody has stood about with a block of the wall that nobody else may lay meanwhile. At a lodge of the 26th one builder had the last six stairs and
 * the claim on one of them, and stood for 325 ticks for a single board to climb on. Ways do not count, however long: whoever walks gets there. Pure.
 */
final class ClaimTime {
    /** Ticks of standing, all in all, after which the block is for whoever comes first. */
    static final int STANDS = 100;
    /** Ticks until the same builder may take that block again. A mate can have it at once. Otherwise it goes round between the same two. */
    static final int REST = 200;

    private int claimed = -1, stood;

    /** @param block the claimed one, or -1, @param still it neither moves nor works at anything in this tick. @return whether the claim is over, once */
    boolean over(int block, boolean still) {
        if (block != claimed) {
            claimed = block;
            stood = 0;
        }
        else if (block >= 0 && still && ++stood > STANDS) {
            stood = 0;
            return true;
        }
        return false;
    }
}
