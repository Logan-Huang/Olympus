package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Reach;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The part of a yard where the furnaces of the crew stand: a level stretch along its edge that somebody can walk to and from. Chosen once for all
 * of them. At a lodge of the 25th the first one was set down where its builder stood, in a hollow behind an arm of the pond, and 22 more
 * followed at six different heights. A visit took 230 ticks there, and 76 where all of them stood on the shore. Pure: the world is read
 * through {@link Ground}, which knows what the crew has seen.
 */
final class KilnGround {
    /** Cells along the edge that a row takes, two furnaces high, and the fewest that are worth a walk. */
    static final int ROOM = 13, LEAST = 4;
    /** Blocks that the way along the row may be longer than the straight one. Round an arm of the water it is ten and more. */
    private static final int ROUND = 5;
    /** Blocks of way that one place more is worth. */
    private static final int PLACE = 6;

    private final Ground ground;
    private final int[] yard;
    private final Predicate<Cell> free;
    private final Map<Long, Map.Entry<Cell, Reach>> lane = new HashMap<>();

    /**
     * @param yard the outermost columns of the path round the house: least x and z, greatest x and z
     * @param ways the places of the yard that somebody can walk to and back from, and what each takes
     * @param free nobody else has something there
     */
    KilnGround(Ground ground, int[] yard, Map<Cell, Reach> ways, Predicate<Cell> free) {
        this.ground = ground;
        this.yard = yard;
        this.free = free;
        for (var way : ways.entrySet()) {
            var at = way.getKey();
            if (at.x() == yard[0] || at.x() == yard[2] || at.z() == yard[1] || at.z() == yard[3])
                lane.merge(column(at.x(), at.z()), way, (a, b) -> a.getValue().cost() <= b.getValue().cost() ? a : b);
        }
    }

    /** Where somebody stands in front of the first furnace, or null when the crew knows no such stretch. Looks at each cell of the edge {@link #ROOM} times. */
    Cell choose() {
        Cell best = null;
        double most = Double.NEGATIVE_INFINITY;
        for (int side = 0; side < 4; side++) {
            var edge = new Cell[side < 2 ? yard[2] - yard[0] + 1 : yard[3] - yard[1] + 1];
            for (int i = 0; i < edge.length; i++) edge[i] = place(side, i);
            for (int start = 0; start < edge.length; start++) {
                int end = start, low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
                for (; end < edge.length && end - start < ROOM && edge[end] != null; end++) {
                    low = Math.min(low, edge[end].y());
                    high = Math.max(high, edge[end].y());
                    if (high - low > 1) break;
                }
                if (end - start < LEAST) continue;
                var at = edge[(start + end) / 2];
                double worth = PLACE * (end - start) - lane.get(column(at.x(), at.z())).getValue().cost();
                if (worth <= most) continue;
                best = at;
                most = worth;
            }
        }
        return best;
    }

    /** The cell to stand in at this place of the edge, with dry ground for a furnace outside of it at the same height. */
    private Cell place(int side, int i) {
        int x = side < 2 ? yard[0] + i : side == 2 ? yard[0] : yard[2], z = side == 0 ? yard[1] : side == 1 ? yard[3] : yard[1] + i;
        var way = lane.get(column(x, z));
        if (way == null) return null;
        var outside = way.getKey().offset(side == 2 ? -1 : side == 3 ? 1 : 0, 0, side == 0 ? -1 : side == 1 ? 1 : 0);
        return Double.isNaN(ground.stand(outside)) || !free.test(outside) ? null : way.getKey();
    }

    /**
     * The places that belong to one row with this one: the way there is about as long as it looks. At a lodge of the 25th the row went on behind an
     * arm of the pond, two blocks wide. A furnace over there took 122 ticks to get to instead of 74, most people swam, and eight never got there.
     * @param ways from {@code ground} to the places of the yard, and back
     */
    static java.util.Set<Cell> row(Cell ground, Map<Cell, Reach> ways) {
        var row = new java.util.HashSet<Cell>();
        ways.forEach((at, way) -> {
            if (way.cost() <= Math.abs(at.x() - ground.x()) + Math.abs(at.y() - ground.y()) + Math.abs(at.z() - ground.z()) + ROUND) row.add(at);
        });
        return row;
    }

    private static long column(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
}
