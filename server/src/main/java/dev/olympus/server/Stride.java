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
}
