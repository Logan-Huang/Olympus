package dev.olympus.server;

/**
 * How often one miner has set out for home with a load from the same landing and is still there. After a few times the load
 * is not worth it. Pure, unit tested.
 */
final class HaulRounds {
    /** Trips begun within this many blocks of each other count as one place, and how many of them are enough. */
    static final int SAME = 6, ENOUGH = 4;
    /** Two trips further apart than this have nothing to do with each other. */
    static final int LATER = 2400;
    /** Ticks without another try. */
    static final int REST = 6000;
    private int x, y, z, tick, count, until;
    private boolean any;

    boolean resting(int now) { return now < until && until - now <= REST; }

    /** @return whether this is one trip too many from here. Hauling rests for a while then. */
    boolean begins(int nx, int ny, int nz, int now) {
        int dx = nx - x, dy = ny - y, dz = nz - z;
        boolean again = any && now >= tick && now - tick < LATER && dx * dx + dy * dy + dz * dz < SAME * SAME;
        if (!again) {
            x = nx;
            y = ny;
            z = nz;
            count = 0;
        }
        any = true;
        tick = now;
        if (++count < ENOUGH) return false;
        any = false;
        until = now + REST;
        return true;
    }
}
