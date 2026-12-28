package dev.olympus.server;

/**
 * A jump up a step, thought through before it is made. Every jump up takes the same nine ticks. What counts is where the body
 * comes down and how fast it still is, and that is decided by three things: it may not run into the step before its feet are up
 * there, it may not come down on its edge, and when the next step follows it must come down far enough before that one to jump
 * again. The last of them is worth a little less speed in the air. Along one line, with the motion of {@link Stride}. Pure.
 */
final class Climb {
    /** What the feet do now: go on along the ground, or jump. In the air only {@code push} counts. */
    record Move(boolean jump, boolean run, int push, double worth) {}

    /**
     * What lies ahead in blocks from the middle of the body.
     *
     * @param edge where the body touches the step, {@code rise} how high that is over the feet when it stands
     * @param next where it touches the step after it, infinite without one, {@code more} how much higher that is
     * @param limit farther than this it must not come down on the last of them
     * @param corner where the way turns on top, infinite when it goes straight on, {@code bend} how much of the motion is still good after that
     * @param run whether the body may run, once its head has come round
     */
    record Steps(double edge, double rise, double next, double more, double limit, double corner, double bend, boolean run) {
        /** The same as seen from so much farther on. */
        Steps from(double gone) { return new Steps(edge - gone, rise, next - gone, more, limit - gone, corner - gone, bend, run); }
        private double pace() { return run ? RUNS : WALKS; }
        /** From the first of them, that far on: the next one is the last that is looked at. */
        Steps after(double gone) { return new Steps(next - gone, more, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 1, run); }
    }

    /** A run on level ground, and a walk. */
    private static final double RUNS = Gait.RUN / (1 - Stride.GROUND_KEEP), WALKS = Gait.WALK / (1 - Stride.GROUND_KEEP);
    /** So much of the body stands on the step when it comes down. */
    private static final double OVER = 0.08;
    /** What a block beyond a right angle costs, against one that need not be walked. */
    private static final double BACK = 0.7;
    private static final double TINY = 1e-6;
    /** So many ticks along the ground before the jump are looked at. */
    private static final int WAIT = 4;
    /** Ticks without a key at the beginning of a jump. The keys come after that, so the body lands as fast as it can. */
    private static final int[] HOLD = {0, 1, 2, 3, 5, 9};
    /** For the step after the next one it does not have to be known that well. */
    private static final int WAIT_THEN = 1;
    private static final int[] HOLD_THEN = {0, 3, 9};
    private static final Move NEVER = new Move(false, false, 0, Double.NEGATIVE_INFINITY);

    /** Farther off than this nobody jumps yet. */
    static final double FAR = 4;

    private Climb() {}

    /** So far a body gets that comes down there with this speed, against one that runs all the time. What carries it past a corner is lost. */
    private static double worth(double x, double speed, int ticks, Steps to) {
        double before = to.corner - x, keeps = before >= 1 ? 1 : to.bend + (1 - to.bend) * Math.max(0, before);
        // Beyond a sharp corner every step has to be taken back.
        return Math.min(x, to.corner) + Math.max(0, -before) * (to.bend - BACK * (1 - to.bend)) + speed * keeps / (1 - Stride.GROUND_KEEP) - ticks * to.pace();
    }

    /**
     * On the ground before the steps.
     *
     * @param speed towards the step, carried into this tick
     * @param turning ticks until the head has come round for a run, none when it looks there
     * @return worth minus infinity when no jump from here comes down where it should
     */
    static Move start(double speed, int turning, Steps to) { return start(speed, turning, to, true); }

    /** Five moments to jump and twelve ways to do it, and for the step after it two and six. At most 7,000 ticks of a motion, when all of them come down. */
    private static Move start(double speed, int turning, Steps to, boolean onward) {
        var best = NEVER;
        double x = 0, v = Math.max(0, speed);
        for (int wait = 0; wait <= (onward ? WAIT : WAIT_THEN); wait++) {
            boolean runs = to.run && wait >= turning;
            for (int gait = runs ? 1 : 0; gait >= 0; gait--) for (int hold : onward ? HOLD : HOLD_THEN) {
                double worth = jump(v, gait > 0, hold, to.from(x), onward);
                // Between two moments that are as good the first one it is.
                worth += x - wait * (to.pace() + 0.02);
                if (worth > best.worth + TINY) best = new Move(wait == 0, gait > 0, hold == 0 ? 1 : 0, worth);
            }
            v += runs ? Gait.RUN : Gait.WALK;
            x += v;
            v *= Stride.GROUND_KEEP;
            if (x > to.edge) break;
        }
        return best;
    }

    /**
     * The key for this tick of a jump that is under way.
     *
     * @param height over the floor it began on
     * @param other the key when no way comes down right any more, after a push for example
     */
    static int air(double speed, double up, double height, boolean run, Steps to, int other) {
        double best = Double.NEGATIVE_INFINITY;
        int push = other;
        for (int hold : HOLD) {
            double worth = fly(0, speed, up, height, 0, run, hold, false, to, true);
            if (worth > best + TINY) { best = worth; push = hold == 0 ? 1 : 0; }
        }
        double back = fly(0, speed, up, height, 0, false, 40, true, to, true);
        return back > best + TINY ? -1 : push;
    }

    /** A run needs the key at the takeoff, however long it is let go of after that. */
    private static double jump(double speed, boolean run, int hold, Steps to, boolean onward) {
        double move = speed + (run ? Stride.SPRINT_BOOST + Gait.RUN : hold == 0 ? Gait.WALK : 0);
        // Right before the step the body leans on it until its feet are up there.
        boolean leans = move > to.edge;
        return fly(leans ? to.edge : move, leans ? 0 : move * Stride.GROUND_KEEP, (Stride.JUMP - Stride.GRAVITY) * Stride.VERTICAL_KEEP, Stride.JUMP, 1, run, hold, false, to, onward);
    }

    /** @param y height over the floor of the takeoff. At most 40 ticks. */
    private static double fly(double x, double v, double up, double y, int tick, boolean run, int hold, boolean back, Steps to, boolean onward) {
        for (int from = tick; tick < 40; tick++) {
            boolean key = tick - from >= hold;
            v = back ? Math.max(0, v - Gait.AIR) : v + (key ? run && hold == 0 ? Stride.AIR_RUN : Gait.AIR : 0);
            double before = y;
            y += up;
            if (up <= 0 && y <= to.rise) {
                // The way down comes first in a tick. The step has to be under the body before that.
                if (before < to.rise - TINY || x < to.edge + OVER) return Double.NEGATIVE_INFINITY;
                x += v;
                return lands(x, v * Stride.AIR_KEEP, tick + 1, to, onward);
            }
            x += v;
            // Against the step.
            if (y < to.rise - TINY && x > to.edge) { x = to.edge; v = 0; }
            v *= Stride.AIR_KEEP;
            up = (up - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
        }
        return Double.NEGATIVE_INFINITY;
    }

    private static double lands(double x, double v, int ticks, Steps to, boolean onward) {
        if (to.next == Double.POSITIVE_INFINITY) return x <= to.limit ? worth(x, v, ticks, to) : Double.NEGATIVE_INFINITY;
        if (x >= to.next) return Double.NEGATIVE_INFINITY;
        return onward ? start(v, 0, to.after(x), false).worth + x - ticks * to.pace() : worth(x, v, ticks, to);
    }
}
