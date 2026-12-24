package dev.olympus.server;

/** Which of a table's three offers to take when only Silk Touch will do. Pure, the numbers are what the menu shows. */
final class SilkPlan {
    /** Looks one visit may pay for. Each costs a level, a lapis and a wooden shovel. */
    static final int LOOKS = 24;
    /** Below this the third offer never reaches Silk Touch on iron. It takes about five bookshelves. */
    static final int WORTH = 13;
    /** Levels to come with. Each look costs one, and with fewer than this most visits end without it. */
    static final int START = 24;

    enum Move { TAKE, AGAIN, WEAK, STOP }

    private SilkPlan() {}

    /** @param named the offers whose shown enchantment is Silk Touch */
    static int offer(int[] costs, boolean[] named, int levels, int lapis) {
        // The cheapest that has it: what it costs beyond that buys nothing anybody needs.
        for (int slot = 0; slot < Math.min(costs.length, named.length); slot++)
            if (named[slot] && costs[slot] > 0 && levels >= Math.max(costs[slot], slot + 1) && lapis >= slot + 1) return slot;
        return -1;
    }

    /**
     * What to do after a look at the offers for the good tool.
     * @param looks how many have been paid for already
     * @param spare plain wooden tools left to spend a level on, which is what changes the offers
     */
    static Move next(int[] costs, boolean[] named, int levels, int lapis, int looks, int spare) {
        if (offer(costs, named, levels, lapis) >= 0) return Move.TAKE;
        if (costs[costs.length - 1] < WORTH) return Move.WEAK;
        // One more look must leave enough for an offer that is worth looking at.
        return looks < LOOKS && spare > 0 && lapis >= 2 && levels > WORTH ? Move.AGAIN : Move.STOP;
    }
}
