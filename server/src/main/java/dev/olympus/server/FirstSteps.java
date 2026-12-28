package dev.olympus.server;

/**
 * Who of a crew begins when. The first step of a builder looks at the place, the packs, the stores and the drawing, and everybody did that in the tick after the order:
 * 53 ms of one tick for 25 of them. So three begin in each, and the last of 25 after eight ticks.
 */
final class FirstSteps {
    static final int AT_ONCE = 3;

    private FirstSteps() {}

    /** @param number of this one in the crew, from zero, @param ticks since the first of them began */
    static boolean waits(int number, int ticks) { return ticks < number / AT_ONCE; }
}
