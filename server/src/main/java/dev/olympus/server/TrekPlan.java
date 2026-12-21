package dev.olympus.server;

/** Pure geometry for long walks: legs that swing aside after a refusal, and a square spiral of search stops. */
final class TrekPlan {
    static final double LEG = 40;
    /** Refused legs swing 30, 60, 90 and 120 degrees to alternating sides. Past that there is no way on. */
    static final int SWINGS = 8;

    private TrekPlan() {}

    record Spot(double x, double z) {
        double distance(double px, double pz) { return Math.hypot(x - px, z - pz); }
    }

    static Spot leg(double x, double z, Spot goal, int detour) {
        double distance = goal.distance(x, z);
        double swing = detour == 0 ? 0 : (detour % 2 == 1 ? 1 : -1) * Math.toRadians(30 * ((detour + 1) / 2));
        double heading = Math.atan2(goal.z() - z, goal.x() - x) + swing;
        double run = Math.min(detour == 0 ? LEG : LEG / 2, Math.max(4, distance));
        return new Spot(x + Math.cos(heading) * run, z + Math.sin(heading) * run);
    }

    /**
     * Stop {@code n} of a square spiral around the start, {@code spacing} blocks apart. Quarter turns let two workers
     * search different sides first. Every cell of the grid is visited once.
     */
    static Spot stop(Spot start, int n, double spacing, int quarter) {
        if (n < 0) throw new IllegalArgumentException("Negative stop");
        int x = 0, z = 0, dx = 1, dz = 0, side = 1, walked = 0, turns = 0;
        for (int i = 0; i <= n; i++) {
            x += dx;
            z += dz;
            if (++walked == side) {
                walked = 0;
                int turn = dx;
                dx = -dz;
                dz = turn;
                if (++turns % 2 == 0) side++;
            }
        }
        for (int i = 0; i < Math.floorMod(quarter, 4); i++) {
            int turn = x;
            x = -z;
            z = turn;
        }
        return new Spot(start.x() + x * spacing, start.z() + z * spacing);
    }
}
