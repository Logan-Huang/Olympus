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

    /**
     * Whether this one of several on the way with such pieces turns round. Those who are at the site or nearer to it go first, so two do not come for one
     * cell. Nobody does while somebody still has to bring more of these.
     * @param sooner pieces with those, @param farther with those who are on the way and have farther to come
     */
    static boolean turns(int left, int sooner, int mine, int farther) { return mine > 0 && sooner < left && left <= sooner + mine + farther; }

    /** The wall waits for this pack: these are the last pieces, or nobody else here has any at the moment. */
    static boolean awaited(Count c) { return last(c) || c.mine() > 0 && c.left() > 0 && c.others() == 0; }

    /**
     * The wall waits for what is handed over as well, and there is enough of it for two. At a lodge one pack held the last 26 boards and the last four panes.
     * Five without work who asked for boards were turned away because of the panes, and the last of those was laid 1,200 ticks later.
     */
    static boolean both(Count given) { return given.mine() >= RowHold.LEAST && awaited(given); }

    /** Somebody came for them the last time, or that is long ago. */
    boolean due(int now) { return now >= next; }

    /** Whoever has earth and nothing to lay may ask for them at once. False when nobody came for them the last time. */
    boolean offer(String piece, int now) {
        if (!due(now)) return false;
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
