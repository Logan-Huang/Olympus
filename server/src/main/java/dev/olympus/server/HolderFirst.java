package dev.olympus.server;

/**
 * Whether somebody lays its own pieces of a kind before a mate gets some of them. A gift costs the two of them 70 ticks and seven for each block between them, and
 * for a single cell the way of the holder is never longer than that and the way of the mate. At a lodge of the 26th one stood at the end of an eave with fourteen
 * stairs and nine open cells beside it, went over the whole house with eight of them, and those cells were laid 500 ticks later on average. At nine lodges a cell
 * that a mate had left to the holder was laid after 180 ticks, and after 450 when somebody called that one away meanwhile.
 *
 * <p>It is the other way round where cells are open all over the house. At a lodge with everything in its store one had 71 of 100 pieces of wood in the pack while up to
 * 31 cells stood free, and three people got something from it in 900 ticks. Then whoever asks gets some at once. Pure.
 */
final class HolderFirst {
    private HolderFirst() {}

    /** Blocks of way that a gift costs beside the one between the two. */
    static final double HAND = 10;
    /** Open cells beside it that are a row. With more than so many there is enough for two. */
    static final int ROW = 3, MOST = 14;
    /** Blocks to a cell that is beside it, along the ground and up. */
    private static final int NEAR = 8, UP = 6;
    /** Ticks after which it brings some all the same. A cell that is left to somebody waits as long. */
    static final int LONG = NearestHand.BUSY;

    static boolean beside(int x, int y, int z) { return Math.max(Math.abs(x), Math.abs(z)) <= NEAR && Math.abs(y) <= UP; }

    /**
     * @param left a mate has left a cell to it that is still open, @param beside open cells for the kind beside it, and nearer to it than to the one who asks
     * @param open cells for the kind on the whole site, @param way blocks between the two, at least, @param waited ticks for which it has refused that kind
     */
    static boolean stays(boolean left, int beside, int open, double way, int waited) {
        return way > WallShare.NEAR && waited <= LONG && (left && open <= MOST || beside >= ROW && beside <= MOST && open <= 2 * beside);
    }
}
