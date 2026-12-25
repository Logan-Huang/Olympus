package dev.olympus.server;

/**
 * Vanilla player motion along one heading over level ground at the default block friction, used to predict a
 * sprint jump before it is made (ADR 0029). Pure; no game state. Speeds are blocks per tick.
 *
 * <p>Each tick the input adds an acceleration to the carried velocity, the body moves by the result, and the
 * carried velocity is then damped: by block friction 0.6 times 0.91 when the tick began on the ground, by 0.91
 * when it began in the air. A sprinting jump adds 0.2 along the facing and 0.42 upward on its takeoff tick.
 * Vertical speed loses 0.08 to gravity and keeps 98% each tick.
 */
final class Stride {
    static final double GRAVITY = 0.08;
    static final double VERTICAL_KEEP = 0.98;
    static final double JUMP = 0.42;
    static final double SPRINT_BOOST = 0.2;
    static final double GROUND_KEEP = 0.6 * 0.91;
    static final double AIR_KEEP = 0.91;
    /** Movement speed 0.1 with the sprint bonus. At friction 0.6 the ground factor is exactly one. */
    static final double SPRINT_ACCEL = 0.13;
    static final double AIR_SPRINT_ACCEL = 0.026;
    /** Ticks of a jump from level ground back to level ground, takeoff and landing ticks included. */
    static final int AIRTIME = 12;

    private Stride() {}

    /**
     * One sprint jump from level ground with sprint and forward held throughout.
     *
     * @param length horizontal distance from takeoff to touchdown
     * @param peak highest rise of the feet above the takeoff floor
     * @param landing horizontal velocity carried into the first tick after touchdown
     */
    record Hop(int ticks, double length, double peak, double landing) {}

    /** The velocity a steady sprint carries from one ground tick into the next. */
    static double steadySprint() {
        return SPRINT_ACCEL * GROUND_KEEP / (1 - GROUND_KEEP);
    }

    /**
     * @param carried horizontal velocity along the heading carried into the takeoff tick (the body's delta movement)
     * @param accel ground acceleration on the takeoff tick; {@link #SPRINT_ACCEL} for full forward input
     * @param airAccel acceleration while airborne; {@link #AIR_SPRINT_ACCEL} for full forward input
     */
    static Hop sprintJump(double carried, double accel, double airAccel) {
        if (!Double.isFinite(carried) || !Double.isFinite(accel) || !Double.isFinite(airAccel)
                || carried < 0 || accel < 0 || airAccel < 0) throw new IllegalArgumentException("Expected finite, forward motion");
        double v = carried + SPRINT_BOOST, vy = JUMP, y = 0, peak = 0, length = 0;
        boolean grounded = true;
        for (int tick = 0; tick < 40; tick++) {
            v += grounded ? accel : airAccel;
            length += v;
            y += vy;
            peak = Math.max(peak, y);
            v *= grounded ? GROUND_KEEP : AIR_KEEP;
            vy = (vy - GRAVITY) * VERTICAL_KEEP;
            grounded = false;
            if (y <= 0) return new Hop(tick + 1, length, peak, v);
        }
        throw new IllegalStateException("A jump from level ground always lands");
    }

    /** The full-input sprint jump. Its length bounds a jump made with less forward input. */
    static Hop sprintJump(double carried) {
        return sprintJump(carried, SPRINT_ACCEL, AIR_SPRINT_ACCEL);
    }

    /**
     * A jump that comes down {@code rise} higher than it began, with the keys held forward all the way.
     *
     * @param early how far the body goes before its feet are up there
     * @param landing how far it has gone when it comes down, infinite when no jump is that high
     */
    record Leap(double early, double landing) {}

    static Leap leap(double carried, boolean sprinting, double rise) { return leap(carried, sprinting, rise, false); }

    /**
     * @param sprinting with a run, which also pushes the takeoff forward
     * @param held back in the air, to come down on a narrow step. At most 40 ticks.
     */
    static Leap leap(double carried, boolean sprinting, double rise, boolean held) {
        double v = carried + (sprinting ? SPRINT_BOOST : 0), vy = JUMP, y = 0, gone = 0, early = 0;
        for (int tick = 0; tick < 40; tick++) {
            v = tick == 0 ? v + (sprinting ? Gait.RUN : Gait.WALK) : held ? Math.max(0, v - Gait.AIR) : v + (sprinting ? AIR_RUN : Gait.AIR);
            gone += v;
            y += vy;
            if (vy > 0 && y < rise) early = gone;
            if (vy <= 0 && y <= rise) return y - vy < rise ? new Leap(early, Double.POSITIVE_INFINITY) : new Leap(early, gone);
            v *= tick == 0 ? GROUND_KEEP : AIR_KEEP;
            vy = (vy - GRAVITY) * VERTICAL_KEEP;
        }
        return new Leap(early, Double.POSITIVE_INFINITY);
    }

    /**
     * Whether two bodies come within {@code gap} of each other in the next {@code ticks}, if both go on as they do now.
     *
     * @param x from the first to the second, {@code vx} how fast the second moves as seen from the first
     */
    static boolean meet(double x, double z, double vx, double vz, int ticks, double gap) {
        double speed = vx * vx + vz * vz;
        double when = speed < 1e-9 ? 0 : Math.clamp(-(x * vx + z * vz) / speed, 0, ticks);
        return Math.hypot(x + vx * when, z + vz * when) < gap;
    }

    /** What the forward key adds in the air during a run. */
    static final double AIR_RUN = 0.0255;

    /** How far a body runs from here until it comes down {@code height} lower, when the ground ends for its heels at {@code edge}. */
    static double runOff(double carried, double edge, double height, boolean sprinting) {
        double x = 0, y = height, up = 0, v = carried;
        boolean ground = true;
        for (int tick = 0; tick < 80; tick++) {
            double move = v + (ground ? sprinting ? Gait.RUN : Gait.WALK : sprinting ? AIR_RUN : Gait.AIR);
            boolean held = ground && x < edge;
            if (!held) {
                up = (up - GRAVITY) * VERTICAL_KEEP;
                y += up;
                if (y <= 0) return x + move;
            }
            x += move;
            v = move * (ground ? GROUND_KEEP : AIR_KEEP);
            ground = held;
        }
        return x;
    }
}
