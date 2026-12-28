package dev.olympus.server;

import java.util.Map;
import java.util.Set;

/**
 * Whoever has the pieces for a whole open row lays them and gives none of them away. At the end of a lodge 42 boards of the ridge
 * could go in, 44 were in two packs, and in 600 ticks two of them were laid: the two waited for earth, gave it away, and handed the
 * boards on to two others, who waited for earth. Pure, unit tested.
 */
final class RowHold {
    private RowHold() {}

    /** Fewer pieces or cells than that pay for no climb of their own. */
    static final int LEAST = 4;
    /** Ticks without a piece laid for which the others leave the holder alone. Nobody sits on the boards. */
    static final int STILL = 200;

    record Cell(int x, int y, int z) {}

    /** Open cells of one kind that lie in a line of at least four along one of the walls. Looks at each cell eight times at the most. */
    static int inRows(Set<Cell> open) {
        int found = 0;
        for (var cell : open) if (run(open, cell, 1, 0) >= LEAST || run(open, cell, 0, 1) >= LEAST) found++;
        return found;
    }

    private static int run(Set<Cell> open, Cell at, int dx, int dz) {
        int length = 1;
        for (int way = -1; way <= 1; way += 2) for (int k = 1; k < LEAST && open.contains(new Cell(at.x + way * k * dx, at.y, at.z + way * k * dz)); k++) length++;
        return length;
    }

    /**
     * How many of its pieces stay with a holder who is asked for them. What it has beyond the open rows may go.
     * @param rows open cells of this kind in rows, @param still ticks since it laid the last one, or since the first one asked for them
     */
    static int keeps(int held, int rows, int still) { return held < LEAST || rows < LEAST || still > STILL ? 0 : Math.min(held, rows); }

    /** There is enough in this pack for a climb of its own soon. Such a builder keeps the earth for one pillar, idle or not. */
    static boolean climbs(Map<String, Integer> held, Map<String, Integer> left) {
        return held.entrySet().stream().anyMatch(e -> !e.getKey().equals("dirt") && e.getValue() >= LEAST && left.getOrDefault(e.getKey(), 0) >= LEAST);
    }
}
