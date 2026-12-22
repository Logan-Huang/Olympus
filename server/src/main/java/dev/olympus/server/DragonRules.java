package dev.olympus.server;

/** Vanilla bow flight, measured from the muzzle. An End crystal's power-six blast reaches twelve blocks. */
final class DragonRules {
    private DragonRules() {}

    static final double ARROW_SPEED = 3.0, GRAVITY = 0.05, DRAG = 0.99, MUZZLE_DROP = 0.1;
    static final double BLAST = 12, STANDOFF_MIN = BLAST + 2, STANDOFF_MAX = 62;
    static final double RETREAT_HEALTH = 10;

    static boolean safeRange(double distance) {
        return distance >= STANDOFF_MIN && distance <= STANDOFF_MAX;
    }

    /** A knockback interrupts drawing, but a short hop isn't the end of a raid. */
    static final class Footing {
        enum State { READY, WAIT, LOST }
        private int disrupted, grounded;

        State check(boolean onGround, double health) {
            if (health <= RETREAT_HEALTH) return State.LOST;
            if (onGround && (disrupted == 0 || ++grounded >= 5)) {
                disrupted = grounded = 0;
                return State.READY;
            }
            if (!onGround) grounded = 0;
            return ++disrupted <= 40 ? State.WAIT : State.LOST;
        }
    }

    // ---- Arrows ----

    /** Height above the muzzle after {@code distance} horizontal blocks at {@code pitch} radians, up positive. */
    static double heightAt(double distance, double pitch) {
        return CombatPlan.heightAt(distance, pitch, ARROW_SPEED, GRAVITY, DRAG);
    }

    /** Ticks a full-power arrow needs to cover {@code distance} horizontal blocks at {@code pitch}. */
    static int flightTicks(double distance, double pitch) {
        return CombatPlan.flightTicks(distance, pitch, ARROW_SPEED, DRAG);
    }

    /**
     * Pitch in radians of the low arc that passes {@code rise} above the muzzle after {@code distance}
     * horizontal blocks, anywhere from 70 degrees down to the steepest arc that still gets there. NaN when no
     * arc reaches. Unlike {@link CombatPlan#elevation} this allows the steep shots tall pillars need.
     */
    static double elevation(double distance, double rise) {
        if (distance < 0.5) return Math.atan2(rise, Math.max(0.01, distance));
        double low = -1.22, peak = low, top = Double.NEGATIVE_INFINITY;
        for (double a = low; a <= 1.45; a += 0.02) {
            double h = heightAt(distance, a);
            if (h > top) {
                top = h;
                peak = a;
            }
        }
        if (top < rise || heightAt(distance, low) > rise) return Double.NaN;
        double high = peak;
        for (int i = 0; i < 48; i++) {
            double mid = (low + high) / 2;
            if (heightAt(distance, mid) < rise) low = mid;
            else high = mid;
        }
        return (low + high) / 2;
    }
}
