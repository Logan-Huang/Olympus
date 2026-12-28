package dev.olympus.server;

/**
 * When somebody who fetches goods from a house has enough. The load is planned in places of the pack, and the visit counted every grab into a box: a stack of bricks out of
 * two half boxes was two, and so was one crafting table with four chests. At s09-dealold and s09-dealold2 the visit ended after nine grabs with 36 stairs still in the last box,
 * and nobody had a stair on the site before tick 2,150. Pure, unit tested.
 */
final class VisitLoad {
    /** Every place out of two boxes. One grab takes 6 to 14 ticks with the way between the boxes, so nobody stands there for more than some 250. */
    static final int GRABS = 2 * HouseTrip.LOAD;

    /** Empty places in the pack before the first grab. */
    private final int before;
    private int grabs;

    VisitLoad(int free) { before = free; }

    void grabbed() { grabs++; }

    /** @param free empty places in the pack now */
    boolean full(int free) { return before - free >= HouseTrip.LOAD || free <= HouseTrip.SPARE || grabs >= GRABS; }
}
