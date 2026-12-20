package dev.olympus.server;

import dev.olympus.server.GlidePhysics.State;

/**
 * Pure flight guidance. Each tick evaluates a bounded set of view pitches, with and without a rocket,
 * by predicting the vanilla glide over a short horizon against observed terrain only. The player then
 * turns its own view and uses its own rockets. Nothing here moves anything.
 */
final class FlightPlan {
    /** Heights known from sight. {@code NaN} means nothing was seen there. */
    interface Ground { double top(int x, int z); }

    enum Mode {
        /** Travel toward a far landing site. */
        CRUISE,
        /** No rockets except to avoid terrain. Owner stop, low durability or a forced landing. */
        LAND_NOW
    }

    record Choice(float yaw, float pitch, boolean rocket, double cost, double clearance) {}

    static final float[] PITCHES = {-42, -32, -24, -18, -13, -9, -6, -3, 0, 4, 9, 16, 26};
    static final int HORIZON = 48;
    /** Glide ratio of the slow approach, between the -10 and -30 degree steady states. */
    static final double APPROACH_RATIO = 4.2;
    /** The level, fast glide loses about one block in ten. */
    static final double CRUISE_RATIO = 9;
    static final double FINAL = 60;
    static final double CRUISE_CLEARANCE = 30;
    /** No rocket this close to the site unless terrain forces one. */
    static final double QUIET = 80;
    /** Never plan to pass closer than this to observed terrain outside the landing zone. */
    static final double MARGIN = 3.5;
    /** Horizontal distance from the site centre that counts as the touchdown zone. */
    static final double ZONE = 2.2;
    /** Half the width of a player's body. Its footprint, not just its centre, has to touch down on clear ground. */
    static final double HALF_WIDTH = 0.3;
    /**
     * With no keys held a body that touches down keeps sliding. Ordinary ground keeps 0.546 of the speed each tick,
     * so it comes to rest within about 2.2 ticks' worth of its touchdown speed.
     */
    static final double SLIDE = 2.2;
    /** A touchdown whose slide would meet a raised edge, a fence or a drop. Far below a strike, far above any fair landing. */
    static final double BUMP = 2e4;
    static final double ROCKET_COST = 55;
    static final double FALL_COST = 40;
    /** Any plan at or above this cost touches terrain outside the landing zone. */
    static final double STRIKE = 1e5;
    static final double SLOW = 0.38;
    static final double FAST = 1.45;
    /** The view turns at most this fast, like a steady hand. The prediction turns it the same way. */
    static final float YAW_RATE = 20, PITCH_RATE = 12;

    private FlightPlan() {}

    /** Desired height of the feet above the site's top surface at this horizontal distance: a slow final
     * approach for the last {@value #FINAL} blocks, a fast ten-to-one glide before it, capped at cruise height. */
    static double profile(double distance, double cruise) {
        double slow = Math.min(distance, FINAL) / APPROACH_RATIO;
        double fast = Math.max(0, distance - FINAL) / CRUISE_RATIO;
        return Math.min(cruise, Math.max(-0.6, slow + fast - 0.6));
    }

    /** Desired horizontal speed: fast far out, slowing through the approach, slow flight at the end. */
    static double speed(double distance) {
        if (distance > 130) return FAST;
        if (distance < 28) return SLOW;
        return SLOW + (FAST - SLOW) * (distance - 28) / 102;
    }

    /** Context for one decision. Coordinates are absolute. */
    record Situation(State state, float yaw, float pitch, double siteX, double siteY, double siteZ, double cruiseTop,
                     int rocketTicks, boolean rocketReady, Mode mode) {
        double distance() { return Math.hypot(siteX - state.x(), siteZ - state.z()); }
    }

    /**
     * Pick a view and whether to fire a rocket. {@code yaws} are absolute candidate headings, tried in order;
     * later headings carry a small extra cost so that the direct bearing wins ties.
     */
    static Choice choose(Situation s, Ground ground, float... yaws) {
        var glide = search(s, ground, false, yaws);
        // Near the site, and in a forced landing, a rocket is only for terrain the glide would strike.
        boolean strike = glide.cost >= STRIKE;
        if (!s.rocketReady || !strike && (s.distance() < QUIET || s.mode == Mode.LAND_NOW)) return glide;
        var boosted = search(s, ground, true, yaws);
        return boosted.cost < glide.cost ? boosted : glide;
    }

    private static Choice search(Situation s, Ground ground, boolean rocket, float... yaws) {
        Choice best = null;
        for (int i = 0; i < yaws.length; i++) {
            for (float pitch : PITCHES) {
                var choice = evaluate(s, ground, yaws[i], pitch, rocket, i * 6.0);
                if (best == null || choice.cost < best.cost) best = choice;
            }
            // A clear heading needs no detour search.
            if (best.clearance >= MARGIN && i == 0) break;
        }
        return best;
    }

    static Choice evaluate(Situation s, Ground ground, float yaw, float pitch, boolean rocket, double bias) {
        State p = s.state;
        double cost = bias;
        int boost = rocket ? GlidePhysics.ROCKET_MIN_TICKS : s.rocketTicks;
        double cruise = s.cruiseTop - s.siteY;
        double minClear = Double.POSITIVE_INFINITY;
        if (rocket) cost += s.mode == Mode.LAND_NOW ? ROCKET_COST * 6 : ROCKET_COST;
        float view = s.yaw, lean = s.pitch;
        for (int k = 1; k <= HORIZON; k++) {
            view = Heading.turn(view, yaw, YAW_RATE);
            lean += Math.clamp(pitch - lean, -PITCH_RATE, PITCH_RATE);
            p = GlidePhysics.step(p, view, lean, k <= boost);
            double d = Math.hypot(s.siteX - p.x(), s.siteZ - p.z());
            // Near the site the whole footprint counts: a body passing a fence or a wall edge clips it with a side.
            double top = d < ZONE + 6 ? footprint(ground, p.x(), p.z())
                    : ground.top((int) Math.floor(p.x()), (int) Math.floor(p.z()));
            if (Double.isNaN(top)) top = s.cruiseTop - CRUISE_CLEARANCE;
            double clear = p.y() - top;
            boolean zone = d <= ZONE && Math.abs(top - s.siteY) < 0.01;
            if (clear <= 0) {
                if (zone) {
                    // Touchdown. Land gently and slowly, inside the zone, and come to rest near the site centre
                    // with the whole body and its slide on clear, level ground.
                    cost += GlidePhysics.landingDamage(p.fall()) > 0 ? 1e6 : 0;
                    double restX = p.x() + p.vx() * SLIDE, restZ = p.z() + p.vz() * SLIDE;
                    if (!clearRollout(ground, p.x(), p.z(), restX, restZ, s.siteY)) cost += BUMP;
                    cost += 120 * p.horizontal() * p.horizontal() + 40 * Math.hypot(s.siteX - restX, s.siteZ - restZ);
                    return new Choice(yaw, pitch, rocket, cost, minClear);
                }
                // Striking terrain anywhere else, or a premature landing.
                cost += STRIKE + 1e3 * Math.max(0, -clear) + 200 * d + (HORIZON - k) * 500;
                return new Choice(yaw, pitch, rocket, cost, Math.min(minClear, clear));
            }
            if (!zone || d > ZONE + 4) minClear = Math.min(minClear, clear);
            // Near the ground keep the fall counter reset: a mushing stall or a steep dive builds it up, and only a
            // flare in time keeps it from landing with the body. Higher up a dive is fine: the counter resets on pull-out.
            if (p.fall() > 2 && clear < 10) cost += FALL_COST * (p.fall() - 2);
            double margin = d < 10 ? Math.min(MARGIN, 0.4 + d * 0.3) : MARGIN;
            if (clear < margin) cost += 400 * (margin - clear) * (margin - clear);
            if ((k & 1) == 0) {
                double want = s.siteY + profile(d, cruise);
                // Over high ground, the profile follows the terrain with clearance.
                if (d > 24) want = Math.max(want, top + MARGIN + 2);
                double error = p.y() - want;
                // Too low is worse than too high: altitude can always be traded for distance.
                cost += (error < 0 ? 1.6 : 0.5) * error * error;
                double v = p.horizontal() - speed(d);
                cost += 30 * v * v;
                if (p.vy() < -0.42 && clear < 14) cost += 900 * (p.vy() + 0.42) * (p.vy() + 0.42);
            }
        }
        double d = Math.hypot(s.siteX - p.x(), s.siteZ - p.z());
        cost += 3 * d;
        return new Choice(yaw, pitch, rocket, cost, minClear);
    }

    /** The highest seen surface under a body's footprint, or {@code NaN} when none of it was seen. */
    static double footprint(Ground ground, double x, double z) {
        double best = Double.NaN;
        for (int corner = 0; corner < 4; corner++) {
            double top = ground.top((int) Math.floor(x + ((corner & 1) == 0 ? -HALF_WIDTH : HALF_WIDTH)),
                    (int) Math.floor(z + ((corner & 2) == 0 ? -HALF_WIDTH : HALF_WIDTH)));
            if (!Double.isNaN(top) && !(top <= best)) best = top;
        }
        return best;
    }

    /**
     * Whether the body's footprint stays on seen ground level with the site from touchdown to rest: nothing more than
     * a step-up higher, nothing more than a block lower. Unseen columns are left to the site checks.
     */
    static boolean clearRollout(Ground ground, double x, double z, double restX, double restZ, double siteY) {
        for (int i = 0; i <= 2; i++) {
            double cx = x + (restX - x) * i / 2, cz = z + (restZ - z) * i / 2;
            for (int corner = 0; corner < 4; corner++) {
                double top = ground.top((int) Math.floor(cx + ((corner & 1) == 0 ? -HALF_WIDTH : HALF_WIDTH)),
                        (int) Math.floor(cz + ((corner & 2) == 0 ? -HALF_WIDTH : HALF_WIDTH)));
                if (!Double.isNaN(top) && (top > siteY + 0.6 || top < siteY - 1.01)) return false;
            }
        }
        return true;
    }

    /** Ticks needed to reach the site at the planned speeds, for durability and rocket budgets. */
    static int ticksToLand(double distance, double height) {
        double cruise = Math.max(0, distance - 70) / FAST;
        double approach = Math.min(distance, 70) / ((FAST + SLOW) / 2);
        double descent = Math.max(0, height - distance / APPROACH_RATIO) / 0.12;
        return (int) Math.ceil(cruise + approach + descent) + 60;
    }

    /** Rough rocket budget for a trip from flat ground: launch, climbs and spare for a go-around. */
    static int rocketsFor(double distance) {
        return 2 + (int) Math.ceil(distance / 220.0);
    }

    /** True when the remaining elytra time no longer covers the remaining trip with a safety margin. */
    static boolean landEarly(int ticksLeft, double distance, double height) {
        return ticksLeft < ticksToLand(distance, height) + 160;
    }
}
