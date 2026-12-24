package dev.olympus.server;

/**
 * The hand of one builder. A held use key places a block every four ticks, fast clicking one about every two. Nobody on a
 * building site clicks faster than that, however many blocks are in reach. Looking and choosing go on in the tick between.
 */
final class ClickPace {
    /** Ticks from one use click of a builder to the next one, at the least. */
    static final int GAP = 2;

    private long next = Long.MIN_VALUE;

    boolean ready(long tick) { return tick >= next; }

    void clicked(long tick) { next = tick + GAP; }
}
