package dev.olympus.server;

/**
 * Pure prediction of vanilla 26.4 elytra flight for planning only. The server's own physics moves the
 * player. Constants follow {@code LivingEntity.updateFallFlyingMovement}, {@code Entity.checkFallDistanceAccumulation}
 * and {@code FireworkRocketEntity.tick}. Pitch uses the game's convention: positive looks down.
 */
final class GlidePhysics {
    static final double GRAVITY = 0.08;
    /** A firework attached to a gliding player pulls the velocity toward 1.5 blocks per tick along the view. */
    static final double ROCKET_SPEED = 1.5;
    /**
     * A rocket lasts 10 × (1 + flight duration) + [0, 5] + [0, 6] ticks: 20 to 31 for the default one-gunpowder
     * rocket. Plan with the shortest.
     */
    static final int ROCKET_MIN_TICKS = 20;
    static final int ROCKET_MEAN_TICKS = 25;

    static int rocketMinTicks(int flightDuration) { return 10 * (1 + Math.max(0, flightDuration)); }

    /** Descending slower than this resets the accumulated fall distance to one block every tick. */
    static final double SAFE_SINK = 0.5;
    /** Vanilla safe fall distance. A landing hurts once accumulated fall distance reaches this plus one. */
    static final double SAFE_FALL = 3;
    /** A side collision while gliding hurts when it removes more than this much horizontal speed. */
    static final double WALL_SPEED = 0.3;
    /** One durability point every 20 gliding ticks. The elytra stops working with one point left. */
    static final int TICKS_PER_DAMAGE = 20;

    private GlidePhysics() {}

    record State(double x, double y, double z, double vx, double vy, double vz, double fall) {
        State(double x, double y, double z, double vx, double vy, double vz) { this(x, y, z, vx, vy, vz, 0); }
        double speed() { return Math.sqrt(vx * vx + vy * vy + vz * vz); }
        double horizontal() { return Math.sqrt(vx * vx + vz * vz); }
    }

    static double lookX(float yaw, float pitch) {
        return Math.sin(Math.toRadians(-yaw)) * Math.cos(Math.toRadians(pitch));
    }

    static double lookY(float pitch) { return -Math.sin(Math.toRadians(pitch)); }

    static double lookZ(float yaw, float pitch) {
        return Math.cos(Math.toRadians(-yaw)) * Math.cos(Math.toRadians(pitch));
    }

    /** Vanilla yaw for a horizontal direction. */
    static float yaw(double dx, double dz) { return (float) Math.toDegrees(Math.atan2(-dx, dz)); }

    /** One tick of gliding with the given view, optionally under an attached rocket. */
    static State step(State s, float yaw, float pitch, boolean rocket) {
        double lx = lookX(yaw, pitch), ly = lookY(pitch), lz = lookZ(yaw, pitch);
        double vx = s.vx, vy = s.vy, vz = s.vz;
        if (rocket) {
            vx += lx * 0.1 + (lx * ROCKET_SPEED - vx) * 0.5;
            vy += ly * 0.1 + (ly * ROCKET_SPEED - vy) * 0.5;
            vz += lz * 0.1 + (lz * ROCKET_SPEED - vz) * 0.5;
        }
        // The accumulated fall distance is clamped to one block before the move whenever sink is slow.
        double fall = vy > -SAFE_SINK && s.fall > 1 ? 1 : s.fall;
        double lean = (float) (pitch * 0.017453292f);
        double lookHor = Math.sqrt(lx * lx + lz * lz);
        double moveHor = Math.sqrt(vx * vx + vz * vz);
        double lift = Math.cos(lean);
        lift *= lift;
        vy += GRAVITY * (-1 + lift * 0.75);
        if (vy < 0 && lookHor > 0) {
            double convert = vy * -0.1 * lift;
            vx += lx * convert / lookHor;
            vy += convert;
            vz += lz * convert / lookHor;
        }
        if (lean < 0 && lookHor > 0) {
            double convert = moveHor * -Math.sin(lean) * 0.04;
            vx += -lx * convert / lookHor;
            vy += convert * 3.2;
            vz += -lz * convert / lookHor;
        }
        if (lookHor > 0) {
            vx += (lx / lookHor * moveHor - vx) * 0.1;
            vz += (lz / lookHor * moveHor - vz) * 0.1;
        }
        vx *= 0.99f;
        vy *= 0.98f;
        vz *= 0.99f;
        if (vy < 0) fall -= vy;
        return new State(s.x + vx, s.y + vy, s.z + vz, vx, vy, vz, fall);
    }

    /** Damage vanilla deals on touching ground with this accumulated fall distance. */
    static int landingDamage(double fall) {
        return Math.max(0, (int) Math.floor(fall + 1e-6 - SAFE_FALL));
    }

    /** Damage from striking a wall that stops the glide this abruptly. */
    static float wallDamage(double before, double after) {
        float damage = (float) ((before - after) * 10 - 3);
        return Math.max(0, damage);
    }

    /** Gliding ticks left before the elytra refuses to open. */
    static int ticksLeft(int maxDamage, int damage, int flightTicks) {
        int points = maxDamage - damage - 1;
        if (points <= 0) return 0;
        // The first point is lost on the next multiple of twenty flight ticks.
        int untilNext = TICKS_PER_DAMAGE - Math.floorMod(flightTicks + 1, TICKS_PER_DAMAGE);
        return untilNext + (points - 1) * TICKS_PER_DAMAGE;
    }
}
