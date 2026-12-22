package dev.olympus.server;

/**
 * Pure geometry for reading a thrown eye of ender. Vanilla 26.4 sends a far eye 12 blocks along the true
 * bearing while it climbs toward eight blocks above the throw, and sends a near eye (within 12 blocks)
 * straight to the stronghold's locate point while it sinks. Only positions the thrower watched are used.
 */
final class EyeBearing {
    /** Vanilla's horizontal step for a far eye. */
    static final double STEP = 12;
    /** Climb or sink, in blocks from the throw height, that settles which way the eye went. */
    static final double SETTLE = 1.5;
    /** A horizontal flight shorter than this has no readable heading. */
    static final double MIN_RUN = 0.75;

    enum Flight { UNKNOWN, FAR, NEAR }

    private EyeBearing() {}

    /** A horizontal ray from a throw point along a unit heading. */
    record Ray(double x, double z, double dx, double dz) {
        Ray {
            double length = Math.hypot(dx, dz);
            if (!(length > 1e-9) || !Double.isFinite(length) || !Double.isFinite(x) || !Double.isFinite(z))
                throw new IllegalArgumentException("Expected a finite heading");
            dx /= length;
            dz /= length;
        }

        /** Minecraft yaw: 0 faces +z (south), 90 faces -x (west). */
        float yaw() { return (float) Math.toDegrees(Math.atan2(-dx, dz)); }

        double[] at(double distance) { return new double[]{x + dx * distance, z + dz * distance}; }

        double baseline(double px, double pz) { return (pz - z) * dx - (px - x) * dz; }

        // A second throw along the first sight line gives almost no parallax.
        Ray survey(int side) { return new Ray(x, z, dx - side * 2 * dz, dz + side * 2 * dx); }

        /** Degrees between two headings, 0 to 180. */
        double angle(Ray other) {
            double dot = Math.max(-1, Math.min(1, dx * other.dx + dz * other.dz));
            return Math.toDegrees(Math.acos(dot));
        }
    }

    /** One watched flight: the spawn point and every sighting of the eye afterwards. */
    static final class Track {
        private final double ox, oy, oz;
        private double lastX, lastY, lastZ, peakY, lowY;
        private int samples, still, hiddenLow;
        private double lastRun;

        Track(double x, double y, double z) {
            ox = x;
            oy = y;
            oz = z;
            lastX = x;
            lastY = y;
            lastZ = z;
            peakY = y;
            lowY = y;
        }

        void see(double x, double y, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return;
            lastX = x;
            lastY = y;
            lastZ = z;
            peakY = Math.max(peakY, y);
            lowY = Math.min(lowY, y);
            samples++;
            double run = run();
            still = run - lastRun < 0.02 ? still + 1 : 0;
            lastRun = Math.max(lastRun, run);
        }

        /**
         * The eye is alive but out of sight. Last seen below its spawn height and never climbing, it went into
         * the ground: a near eye sinking toward the locate point under the thrower.
         */
        void hidden() {
            if (samples >= 4 && lastY < oy - 0.3 && peakY - oy < SETTLE) hiddenLow++;
        }

        int samples() { return samples; }
        double run() { return Math.hypot(lastX - ox, lastZ - oz); }
        double lastX() { return lastX; }
        double lastY() { return lastY; }
        double lastZ() { return lastZ; }
        double originX() { return ox; }
        double originZ() { return oz; }

        /** The heading the eye flew, or null if it has not moved far enough to tell. */
        Ray ray() { return run() < MIN_RUN ? null : new Ray(ox, oz, lastX - ox, lastZ - oz); }

        /**
         * A far eye climbs; a near one sinks toward the locate point below. A near eye that stopped short of
         * the full step is also near even before it has sunk far, once it has hung still for a while.
         */
        Flight flight() {
            if (samples < 4) return Flight.UNKNOWN;
            boolean rose = peakY - oy >= SETTLE, sank = oy - lowY >= SETTLE;
            if (rose && !sank && run() >= 3) return Flight.FAR;
            if (sank && !rose) return Flight.NEAR;
            if (hiddenLow >= 10 && !rose) return Flight.NEAR;
            // Below the locate height a near eye climbs too. It still stops short of the full step.
            if (still >= 8 && samples >= 20) return run() >= STEP - 2 ? Flight.FAR : Flight.NEAR;
            return Flight.UNKNOWN;
        }

        /** For a near flight, where the stronghold's locate point lies horizontally. */
        double[] target() { return new double[]{lastX, lastZ}; }
    }

    /**
     * Intersect two headings from different throw points. Returns the meeting point only if both rays point
     * toward it, they are at least {@code minAngle} degrees apart and it is within {@code limit} blocks.
     */
    static double[] intersect(Ray a, Ray b, double minAngle, double limit) {
        double cross = a.dx * b.dz - a.dz * b.dx;
        if (Math.abs(cross) < Math.max(1e-9, Math.sin(Math.toRadians(minAngle)))) return null;
        double wx = b.x - a.x, wz = b.z - a.z;
        double t = (wx * b.dz - wz * b.dx) / cross;
        double u = (wx * a.dz - wz * a.dx) / cross;
        if (t < 0 || u < 0 || t > limit || u > limit) return null;
        return new double[]{a.x + a.dx * t, a.z + a.dz * t};
    }

    static double[] fix(Ray a, Ray b) {
        if (a == null || b == null || Math.abs(a.baseline(b.x, b.z)) < 12) return null;
        return intersect(a, b, 0.35, 4096);
    }

    /**
     * How far to walk before the next throw. With a triangulated estimate, stop short of it; otherwise walk a
     * fixed leg. Never return less than {@code min}, and never more than {@code max}.
     */
    static double leg(double[] estimate, double x, double z, double min, double max) {
        if (estimate == null) return max;
        double remaining = Math.hypot(estimate[0] - x, estimate[1] - z);
        return Math.max(min, Math.min(max, remaining - 8));
    }
}
