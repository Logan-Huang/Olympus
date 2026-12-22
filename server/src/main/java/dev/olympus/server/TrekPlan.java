package dev.olympus.server;

/** Pure geometry for a search on foot: glances to either side, and a square spiral of stops. */
final class TrekPlan {
    /** Monsters appear in the open from about 13,000 and burn from about 23,500. Digging in takes a few seconds. */
    static final int EVENING = 12_600, MORNING = 23_500;

    private TrekPlan() {}

    /** Time to be under cover, by the clock of the day. */
    static boolean dark(long dayTime) { return dayTime >= EVENING && dayTime < MORNING; }

    record Spot(double x, double z) {
        double distance(double px, double pz) { return Math.hypot(x - px, z - pz); }
    }

    record Gaze(float turn, float pitch) {}

    /**
     * Glance {@code n} of someone looking around as they walk: how far to turn from the way they face, and how far
     * down. Two in three meet level ground evenly between 5 and 64 blocks out, so a small pool on a plain is noticed
     * in passing. The third is for slopes, up or down.
     */
    static Gaze gaze(int n) {
        // An even, never repeating spread over both ranges (the plastic-number sequence).
        double across = (0.5 + n * 0.7548776662466927) % 1, down = (0.5 + n * 0.5698402909980532) % 1;
        float turn = (float) (200 * across - 100);
        return new Gaze(turn, (float) (n % 3 == 2 ? 40 * down - 10 : Math.toDegrees(Math.atan2(EYE, 5 + 59 * down))));
    }

    /** Eye height above level ground. */
    private static final double EYE = 1.62;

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
