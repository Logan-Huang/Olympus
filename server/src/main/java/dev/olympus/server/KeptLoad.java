package dev.olympus.server;

/**
 * What a builder is on the way down for: a load of the site's own plan, stones for the fire for example, or what is done in the furnaces. At the bottom
 * the choice of the next job came first, found a cell of ground and sent them back in. In three lodges of the 26th 39 to 45 of 64 to 94 such ways ended like
 * that, often with the stones still in the pack. Pure, so ticks come from the caller.
 */
final class KeptLoad {
    /** Ticks at the bottom after which it is an old plan, and ticks for all of it. Three legs of the way take about half of that. */
    static final int HOLD = 200, MOST = 600;

    enum End {
        /** The errand has begun. */ BEGUN,
        /** The plan has nothing for this builder any more. */ GONE,
        /** Other work took the whole time. */ LATE,
        /** Somebody else wants something, or the builder is gone. */ CALLED
    }

    private String load, first;
    private int left, down;
    private boolean takes, brings;

    /** On the way for this. Another leg of the same way changes nothing about when it began, only the bottom is still ahead.
     * @param takes only to take out what is done in the furnaces, @param brings to put something into them */
    void goes(String load, boolean takes, boolean brings, int now) {
        this.takes = takes;
        this.brings = brings;
        if (this.load == null) {
            left = now;
            first = null;
        }
        down = -1;
        this.load = load;
    }

    boolean open() { return load != null; }

    /** On the way to the furnaces for what is done there, so nobody else has to go. Not for good when nothing comes of it. */
    boolean takes(int now) { return load != null && takes && now - left <= MOST; }

    /** On the way there with something to put in. */
    boolean brings(int now) { return load != null && brings && now - left <= MOST; }

    /** At the bottom and about to choose. False once that is too long ago. */
    boolean holds(int now) {
        if (load == null) return false;
        if (down < 0) down = now;
        return now - down <= HOLD && now - left <= MOST;
    }

    /**
     * Whether the job that the ordinary choice has found comes before the load.
     * @param awaited others wait for that cell, or for the ground in it to go, @param ground it is ground, @param atHand the arm gets there from here
     */
    static boolean before(boolean awaited, boolean ground, boolean atHand) { return awaited || atHand && !ground; }

    /** Such a job. For the log. */
    void first(String job) { if (first == null) first = job; }

    /** That is all about this one. For the log: what it was, how long the way and the time at the bottom took, and how it ended. */
    String end(End end, int now) {
        if (load == null) return "";
        String line = "load=\"" + load + "\" way=" + ((down < 0 ? now : down) - left) + " bottom=" + (down < 0 ? 0 : now - down)
                + " end=" + end.name().toLowerCase(java.util.Locale.ROOT) + " first=" + (first == null ? "-" : first);
        load = null;
        return line;
    }
}
