package dev.olympus.server;

/** Approximate a short cast with gravity and drag. Never adjust the real projectile. */
final class FishingLine {
    private FishingLine() {}

    static double slope(double distance, double drop) {
        double low = -0.5;
        double high = 2;
        for (int i = 0; i < 12; i++) {
            double slope = (low + high) * 0.5;
            double vx = 0.6 / Math.hypot(1, slope) + 0.5;
            double vy = vx * slope;
            double x = 0.3;
            double y = 0;
            for (int t = 0; t < 20 && x < distance; t++) {
                vy += 0.03;
                y += vy * Math.min(1, (distance - x) / vx);
                x += vx;
                vy *= 0.92;
                vx *= 0.92;
            }
            if (y < drop) low = slope;
            else high = slope;
        }
        return (low + high) * 0.5;
    }

    /** Let the first splash settle, then react to an abrupt downward dip visible on the float. */
    static boolean bite(int ticks, double verticalSpeed) {
        return ticks >= 28 && verticalSpeed < -0.18;
    }
}
