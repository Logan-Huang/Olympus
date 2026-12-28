package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/**
 * How many blocks a climb to a log or a leaf takes, as far as one of the crew has found out. At two lodges of the 25th fifteen and
 * twenty-two people walked under the same two crowns one after the other, looked for a place to climb and found that they had no earth
 * for it: 107 and 271 times for 49 and 73 logs, each of them for itself. What one finds out goes for all, and for the rest of that
 * crown, because the same ground lies under it. Pure, at most {@link #MOST} entries.
 */
final class CrownClimbs {
    static final int MOST = 24;
    /** Blocks sideways within which the same ground lies under a crown. */
    static final int NEAR = 3;
    /** Ticks for which an answer holds. The ground under the tree goes away meanwhile. */
    static final int HOLDS = 1200;

    private record Try(int x, int y, int z, int height, int until) {}

    private final List<Try> tries = new ArrayList<>();

    /** Somebody stood under it without enough to climb on. @param height blocks that the lowest climb takes */
    void failed(int x, int y, int z, int height, int now) {
        tries.removeIf(at -> now >= at.until || at.x == x && at.y == y && at.z == z);
        if (tries.size() >= MOST) tries.removeFirst();
        tries.add(new Try(x, y, z, height, now + HOLDS));
    }

    /** Blocks that a climb to this cell takes, by the nearest answer, or 0 when nobody knows or none is needed. */
    int height(int x, int y, int z, int now) {
        int nearest = Integer.MAX_VALUE, height = 0;
        for (var at : tries) {
            int away = Math.max(Math.abs(at.x - x), Math.abs(at.z - z));
            if (now >= at.until || away > NEAR) continue;
            int far = away * 8 + Math.abs(at.y - y);
            if (far > nearest) continue;
            nearest = far;
            height = Math.max(0, at.height + y - at.y);
        }
        return height;
    }
}
