package dev.olympus.server;

/**
 * The table that a builder has just broken off, up to when it is in the pack. Whoever comes past picks it up as well, as with every loose item. Then the owner
 * stood at the empty place for 120 ticks and took the whole job for a failure, though the tool was made. Pure.
 */
final class LooseTable {
    /** Ticks from the last sight of it. Whatever goes after that has not been seen going. */
    static final int FRESH = 2;

    private int seen = Integer.MIN_VALUE;

    void seen(int now) { seen = now; }

    /** @param there whether the item still lies there, @param another whether another one lies there that nobody claims */
    boolean taken(boolean there, boolean another, int now) { return !there && !another && seen >= now - FRESH; }
}
