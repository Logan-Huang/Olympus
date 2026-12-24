package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Every place a builder can walk to over ground its crew knows. Asked before a walk, so that nobody sets out for the far
 * side of a wall. {@code whole} means that no other way starts here: no unseen cell beside it, no ladder, no end of the
 * search. The ground outside the yard leads only back into it. Pure: the world is read through {@link Ground}.
 */
record YardReach(Set<Cell> cells, boolean whole) {
    /** Places looked at for one answer. The yard of the largest house of the design studio has more, and stays open then. */
    static final int MOST = 1500;
    /** Of the places without a known way so many are tried all the same. The walker may see one that the crew does not know. */
    private static final int BLIND = 2;
    /** So far down a route of the yard still goes. */
    private static final int DROP = 4;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static YardReach from(Ground ground, Cell feet, double standing, Cell min, Cell max) {
        var cells = SchematicRoute.reach(ground, Map.of(feet, 0.0), standing, min, max, MOST, false).keySet();
        return new YardReach(cells, !cells.isEmpty() && cells.size() < MOST && closed(ground, cells, min, max));
    }

    private static boolean closed(Ground ground, Set<Cell> cells, Cell min, Cell max) {
        for (var at : cells) for (var side : SIDES) {
            var beside = at.offset(side[0], 0, side[1]);
            if (beside.x() < min.x() || beside.z() < min.z() || beside.x() > max.x() || beside.z() > max.z()) continue;
            if (ground.rung(beside) != null || !seen(ground, beside)) return false;
        }
        return true;
    }

    /** Whether the crew knows all that decides if somebody steps up, over or down there. At most eight cells. */
    private static boolean seen(Ground ground, Cell beside) {
        if (!ground.known(beside) || !ground.known(beside.offset(0, 1, 0))) return false;
        // Onto a block it takes room for the head above it.
        if (!ground.clear(beside)) return !ground.clear(beside.offset(0, 1, 0)) || ground.known(beside.offset(0, 2, 0));
        for (int dy = -1; dy >= -DROP - 1; dy--) {
            var under = beside.offset(0, dy, 0);
            if (!ground.known(under)) return false;
            if (!ground.clear(under)) return true;
        }
        return true;
    }

    /** Places with a known way first, each part in the order it came. */
    <T> List<T> order(List<T> places, Function<T, Cell> feet) {
        var out = new ArrayList<T>(places.size());
        var blind = new ArrayList<T>();
        for (var place : places) (cells.contains(feet.apply(place)) ? out : blind).add(place);
        out.addAll(whole && blind.size() > BLIND ? blind.subList(0, BLIND) : blind);
        return out;
    }
}
