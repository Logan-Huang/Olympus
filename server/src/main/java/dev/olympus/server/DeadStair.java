package dev.olympus.server;

/**
 * Where a search for the stairs home has just found no way out. The same search from the same spot finds the same, and one person under a lake was sent on
 * it eleven times in a row. For a while somebody there gets another errand. Pure, unit tested.
 */
final class DeadStair {
    /** Within this many blocks it is the same spot. */
    static final int SAME = 6;
    /** Ticks until another search may be worth it. */
    static final int REST = 2400;
    private int x, y, z, until;
    private boolean any, placed;

    static boolean says(String failure) {
        return failure.startsWith("following the stairs home") && failure.contains("no visible way out");
    }

    /** The result comes without a place. It is where the body stands at the next question. */
    void failed(int now) {
        any = true;
        placed = false;
        until = now + REST;
    }

    boolean near(int nx, int ny, int nz, int now) {
        if (!any || now >= until || until - now > REST) return false;
        if (!placed) {
            x = nx;
            y = ny;
            z = nz;
            placed = true;
        }
        int dx = nx - x, dy = ny - y, dz = nz - z;
        return dx * dx + dy * dy + dz * dz < SAME * SAME;
    }
}
