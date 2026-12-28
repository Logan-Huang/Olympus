package dev.olympus.server;

/**
 * Which way a swimmer holds while no bank is in sight: one of eight bearings, 45 degrees apart. A bearing ends at an edge, or when it has brought nothing for
 * 120 ticks, as in a flooded tunnel with a current. It used to end after 120 ticks in any case. That is twelve blocks, and all eight together make a ring: in a
 * lake wider than that three residents went round in the middle for 1,700 to 2,500 ticks, until the house was built without them. Pure.
 */
final class SwimBearing {
    static final int LEG = 120;
    private static final int EDGE = 8;
    /** Blocks in one leg that are worth another one the same way. */
    private static final double GAIN = 6;

    private int ticks, began = -1;
    private double x, z;

    /** 0 to 7, and on from there for whoever has tried them all. */
    int choice() { return ticks / LEG; }

    /** Something stands in the way, or no water is to be seen there. */
    void blocked() { ticks += EDGE; }

    /** Open water ahead, and the swimmer is here. */
    void clear(double atX, double atZ) {
        if (began != choice()) {
            began = choice();
            x = atX;
            z = atZ;
        }
        if (++ticks % LEG == 0 && Math.hypot(atX - x, atZ - z) >= GAIN) {
            ticks -= LEG;
            x = atX;
            z = atZ;
        }
    }

    /** This bearing begins once more. */
    void again() { ticks = choice() * LEG + 1; }

    /** Ticks of the leg that have passed. */
    int leg() { return ticks % LEG; }
}
