package dev.olympus.server;

/**
 * The last pieces of one kind, in the pack of somebody who cannot lay them just now. At a lodge with eleven blocks open the last
 * eight panes went along to dig earth for a climb. That took 619 ticks, and the house stood for 1,100 while the others had earth
 * and nothing to do.
 */
final class LastPieces {
    /** Ticks for which the pieces are on offer, and until the same worker offers any again. After that it digs its own earth. */
    static final int OFFER = 200, AGAIN = 1200;
    private String item = "";
    private int until = Integer.MIN_VALUE, next = Integer.MIN_VALUE;

    /** @param mine pieces in this pack, @param left still to lay, @param others in the other packs at the site */
    record Count(int mine, int left, int others) {}

    /** Nobody has to bring any more of these, and without this pack the others do not have enough. */
    static boolean last(Count c) { return c.mine() > 0 && c.others() < c.left() && c.left() <= c.mine() + c.others(); }

    /** The wall waits for this pack: these are the last pieces, or nobody else here has any at the moment. */
    static boolean awaited(Count c) { return last(c) || c.mine() > 0 && c.left() > 0 && c.others() == 0; }

    /** Whoever has earth and nothing to lay may ask for them at once. False when nobody came for them the last time. */
    boolean offer(String piece, int now) {
        if (now < next) return false;
        item = piece;
        until = now + OFFER;
        next = now + AGAIN;
        return true;
    }

    boolean offers(String piece, int now) { return now < until && piece.equals(item); }
    /** Stays within reach meanwhile. */
    boolean stays(int now) { return now < until; }
    /** Handed over, or laid after all. */
    void over() { until = Integer.MIN_VALUE; }
}
