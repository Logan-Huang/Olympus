package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/** A river-facing walk between wheat beds, edged with a matching batch of low wooden slabs. */
final class GardenLayout {
    enum Kind { TRIM, PATH, WHEAT, GRASS }
    record Tile(int right, int forward, Kind kind) {}
    static final int SEEDS = 7; // Six plants plus a reserve.
    static final int HOE = 6;
    static final int SHOVEL = 9;
    static final int TRIM = 6;
    static final List<Tile> TILES = layout();
    static final List<Tile> ROWS = TILES.stream().filter(t -> t.kind == Kind.WHEAT).toList();
    static final List<Tile> RAIN_BED = TILES.stream()
            .filter(t -> Math.abs(t.right) <= 1 && Math.abs(t.forward) <= 1).toList();

    private GardenLayout() {}

    private static List<Tile> layout() {
        var tiles = new ArrayList<Tile>();
        for (int x = -2; x <= 2; x++) for (int z = 2; z >= -2; z--) {
            var kind = Math.abs(x) == 2 ? (z % 2 == 0 ? Kind.TRIM : Kind.GRASS)
                    : x == 0 || Math.abs(z) == 2 ? Kind.PATH : Kind.WHEAT;
            tiles.add(new Tile(x, z, kind));
        }
        // Lay the edge and ends first. Cut the path underfoot after its other eight cells.
        tiles.sort(java.util.Comparator.comparingInt(t -> t.kind.ordinal() * 2
                + (t.forward == 0 && t.right == 0 ? 1 : 0)));
        return List.copyOf(tiles);
    }
}
