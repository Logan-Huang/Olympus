package dev.olympus.server;

/** Pure breath and route arithmetic for swimming. Vanilla air: 300 ticks, minus one per tick under water, plus four per tick in air. */
final class SwimPlan {
    static final int MAX_AIR = 300;
    /** A swimmer never plans to let the air supply fall below this. */
    static final int SAFE_FLOOR = 90;
    /** Conservative sprint-swim speed under water, in blocks per tick. */
    static final double DIVE_SPEED = 0.16;
    /** Conservative rise toward the surface, in blocks per tick. */
    static final double RISE_SPEED = 0.14;
    /** Surface swimming with jump held, in blocks per tick. */
    static final double SURFACE_SPEED = 0.1;
    static final int DWELL = 12;
    /** Entering, finding the exit and climbing out cost about this many blocks of walking. */
    static final double ENTRY = 6;
    /** One block of swimming costs about this many blocks of walking. */
    static final double SWIM_COST = 2.2;
    /** Nobody swims farther than this to save a walk. */
    static final double LONGEST = 64;

    private SwimPlan() {}

    /** Ticks needed to get the head above water from this depth below the surface and this distance from open air. */
    static int toSurface(double depth, double horizontal) {
        return (int) Math.ceil(Math.max(0, depth) / RISE_SPEED + Math.max(0, horizontal) / DIVE_SPEED) + 6;
    }

    /** Whether one breath covers the way down, a short stay and the way back with the floor still in reserve. */
    static boolean canDive(int air, double distance, double depth) {
        int out = (int) Math.ceil(distance / DIVE_SPEED);
        return air - out - DWELL - toSurface(depth, 0) >= SAFE_FLOOR;
    }

    /** Turn back now: the remaining air above the floor no longer covers the way up plus a margin. */
    static boolean mustSurface(int air, double depth, double horizontal) {
        return air - SAFE_FLOOR <= toSurface(depth, horizontal) + 10;
    }

    /** Ticks treading water at the surface to refill to {@code target}. */
    static int refill(int air, int target) {
        return Math.max(0, (int) Math.ceil((Math.min(target, MAX_AIR) - air) / 4.0));
    }

    /** A crossing beats walking around when its weighted length plus entry is shorter than the detour. */
    static boolean preferSwim(double swim, double detour) {
        if (swim <= 0 || swim > LONGEST) return false;
        return swim * SWIM_COST + ENTRY < detour;
    }

    /** A lower bound on walking around water that extends at least {@code left} and {@code right} blocks to either side. */
    static double detour(double swim, double left, double right) {
        return 2 * Math.min(left, right) + swim + 2;
    }
}
