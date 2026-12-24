package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/**
 * A wheat field of nine by nine round one source of water, which keeps all of it wet. Only every second row is sown: wheat
 * with tilled, empty ground on both sides ripens three times as fast as a full bed. Plain numbers, without any Minecraft class.
 */
final class WheatRows {
    private WheatRows() {}

    record Tile(int x, int z, boolean sown) {}

    static final int REACH = 4;
    /** Sown plants of one whole field, and with fewer of them than this the ground is not worth the work. */
    static final int PLANTS = 36, LEAST = 20;
    /** Seeds for a start. Every harvest brings more. */
    static final int SEEDS = 12;
    /** On wet ground with free sides a plant takes about 28,000 ticks, and most of them are done by then. */
    static final int GROWTH = 30_000, AGAIN = 6000;
    /** Row by row and back and forth, so that a worker walks it once. The middle is the water. */
    static final List<Tile> TILES = tiles();

    private static List<Tile> tiles() {
        var tiles = new ArrayList<Tile>();
        for (int x = -REACH; x <= REACH; x++) for (int i = -REACH; i <= REACH; i++) {
            int z = (x & 1) == 0 ? i : -i;
            if (x != 0 || z != 0) tiles.add(new Tile(x, z, (x & 1) != 0));
        }
        return List.copyOf(tiles);
    }

    /** Fields that a crew keeps for this much wheat. More of them would not be cut before the work is over. */
    static int fields(int wheat) { return Math.clamp(Math.ceilDiv(wheat, PLANTS), 1, 3); }
}
