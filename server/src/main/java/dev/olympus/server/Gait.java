package dev.olympus.server;

/**
 * Which way the keys push a body that has to be at a place: at full speed, and braking as late as still does it. One tick
 * after the other, with the motion of {@link Stride}. A key is down or it is not, nobody presses it halfway. Pure.
 */
final class Gait {
    /** What a held key adds to the motion in a tick: at a walk, at a run and in the air. */
    static final double WALK = 0.098, RUN = 0.1274, AIR = 0.0196;
    /** A body leaves an edge with its heels, half its width behind the middle. */
    static final double HEEL = 0.3;
    /** So far off the middle a body still falls between two walls. */
    static final double NARROW = 0.17;
    /** So fast to the side nobody jumps. In the air there is hardly a way to correct it. */
    static final double SKEW = 0.08;
    /** How far a motion carries without a key, and how near to the middle that has to end. */
    private static final double SLIDE = 1 / (1 - Stride.GROUND_KEEP), NEAR = 0.08;
    private static final double RESTING = -Stride.GRAVITY * Stride.VERTICAL_KEEP;

    private Gait() {}

    /** A direction of length one, or none. */
    record Push(double x, double z) {
        static final Push NONE = new Push(0, 0);

        private static Push of(double x, double z, double accel) {
            double size = Math.hypot(x, z);
            return size < accel / 2 ? NONE : new Push(x / size, z / size);
        }
    }

    /**
     * Over level ground.
     *
     * @param dx how far the place is, {@code vx} the motion carried into this tick
     * @param stop whether the body comes to rest there, or goes on from there another way
     */
    static Push level(double dx, double dz, double vx, double vz, boolean stop, boolean run) {
        double gap = Math.hypot(dx, dz), accel = run ? RUN : WALK, top = accel / (1 - Stride.GROUND_KEEP);
        // The rest of the way it slides.
        if (gap < 1e-6 || stop && Math.hypot(dx - vx * SLIDE, dz - vz * SLIDE) < NEAR) return Push.NONE;
        // What this tick leaves over, the opposite key takes away in the next one.
        double pace = !stop ? top : Math.min(top, gap <= WALK / Stride.GROUND_KEEP ? gap : (gap + WALK) / (1 + Stride.GROUND_KEEP));
        return Push.of(dx / gap * pace - vx, dz / gap * pace - vz, accel);
    }

    /** To a place on the building site where somebody works from: over level ground, and at rest there. */
    static Push rest(double dx, double dz, double vx, double vz, boolean run) {
        return near(dx, dz, vx, vz) ? Push.NONE : level(dx, dz, vx, vz, true, run);
    }

    /**
     * Whether the body slides to within half of what one more press of a key would carry. To press again brings it no nearer,
     * it only swings from side to side.
     */
    static boolean near(double dx, double dz, double vx, double vz) {
        return Math.hypot(dx - vx * SLIDE, dz - vz * SLIDE) < WALK * SLIDE / 2 + 0.002;
    }

    /**
     * Off an edge or through the air, down to a landing. In the direction of the landing and across to it.
     *
     * @param along how far the middle of the landing is ahead, {@code across} how far to the side
     * @param edge how far ahead the ground ends for the heels, zero in the air
     * @param rise motion upward, {@code height} of the feet over the landing
     * @param room how far behind the middle of the landing the body may touch down
     */
    static Push down(double along, double across, double forward, double sideways, double edge, double rise, double height, double room) {
        boolean ground = edge > 0;
        double drift = across - sideways * (ground ? SLIDE : 4);
        double side = Math.abs(drift) <= 0.06 ? 0 : Math.signum(drift);
        // First into line with the shaft, then into it.
        if (ground && edge < 0.35 && Math.abs(across) > NARROW) return Push.of(-Math.signum(forward) * (Math.abs(forward) > 0.03 ? 1 : 0), side, 0);
        int ahead = -1;
        for (int push = 1; push >= 0; push--) if (lands(push, forward, edge, rise, height) <= along + room) { ahead = push; break; }
        // Nobody is pushed back from a landing that still lies ahead.
        if (ahead < 0 && !ground && lands(-1, forward, edge, rise, height) < along - HEEL) ahead = 0;
        return ahead == 0 && side == 0 ? Push.NONE : Push.of(ahead, side, 0);
    }

    /** How far ahead a body touches down that pushes this way now and brakes from the next tick on. At most 80 ticks. */
    static double lands(int push, double speed, double edge, double rise, double height) {
        double x = 0, v = speed, y = height, up = edge > 0 ? RESTING : rise;
        boolean ground = edge > 0;
        for (int tick = 0; tick < 80; tick++) {
            double accel = ground ? WALK : AIR;
            double move = tick == 0 ? v + push * accel : v > 0 ? Math.max(0, v - accel) : Math.min(0, v + accel);
            boolean held = ground && x < edge;
            if (!held) {
                y += up;
                if (up < 0 && y <= 0) return x + move;
                up = (up - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
            }
            x += move;
            v = move * (ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP);
            if (held && tick > 0 && move == 0) return x;
            ground = held;
        }
        return x;
    }
}
