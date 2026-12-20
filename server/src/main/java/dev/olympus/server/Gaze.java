package dev.olympus.server;

/**
 * Eased head motion for casual looking. A turn speeds up, slows near the target and may drift a
 * little past it before settling, like a hand on a mouse. Aiming for work or combat never uses this:
 * those keep their exact and immediate look. Pure arithmetic, so it is unit tested without a server.
 */
final class Gaze {
    /** One axis of a look in progress. */
    static final class Axis {
        float velocity;

        /** Advance {@code current} toward {@code target} by one tick and return the new angle. */
        float step(float current, float target, float maxSpeed, boolean wrap) {
            float error = wrap ? wrap(target - current) : target - current;
            if (Math.abs(error) < 0.15f && Math.abs(velocity) < 0.4f) {
                velocity = 0;
                return target;
            }
            // Brake in proportion to the remaining error. Acceleration is limited, so a turn eases in.
            float desired = Math.clamp(error * BRAKE, -maxSpeed, maxSpeed);
            float accel = Math.max(0.6f, maxSpeed * ACCEL);
            velocity += Math.clamp(desired - velocity, -accel, accel);
            float next = current + velocity;
            return wrap ? wrap(next) : next;
        }

        void reset() { velocity = 0; }
    }

    static final float BRAKE = 0.3f;
    static final float ACCEL = 0.35f;
    /** Never more than this many degrees in one tick, whatever the habit says. */
    static final float CEILING = 14f;

    private Gaze() {}

    /** Degrees folded into [-180, 180), as Minecraft's own wrapDegrees. */
    static float wrap(float degrees) {
        float folded = degrees % 360f;
        if (folded >= 180f) folded -= 360f;
        if (folded < -180f) folded += 360f;
        return folded;
    }

    static float speed(float turnRate) { return Math.clamp(turnRate, 2f, CEILING); }

    /** Yaw that faces {@code dx, dz} from the eyes, in Minecraft's convention. */
    static float yaw(double dx, double dz) { return (float) Math.toDegrees(Math.atan2(-dx, dz)); }

    static float pitch(double dx, double dy, double dz) {
        return (float) Math.clamp(-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))), -60.0, 60.0);
    }
}
