package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToDoubleBiFunction;

/**
 * Every place a builder can walk to over ground its crew knows. Asked before a walk, so that nobody sets out for the far
 * side of a wall. {@code whole} means that no other way starts here: no unseen cell beside it, no ladder, no end of the
 * search. The ground outside the yard leads only back into it. Pure: the world is read through {@link Ground}.
 */
record YardReach(Map<Cell, SchematicRoute.Reach> ways, boolean whole) {
    /** Places looked at for one answer. The yard of the largest house of the design studio has more, and stays open then. */
    static final int MOST = 1500;
    /** Of the places without a known way so many are tried all the same. The walker may see one that the crew does not know. */
    private static final int BLIND = 2;
    /** So far down a route of the yard still goes. */
    private static final int DROP = 4;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static YardReach from(Ground ground, Cell feet, double standing, Cell min, Cell max) {
        var ways = SchematicRoute.reach(ground, Map.of(feet, 0.0), standing, min, max, MOST, false);
        var cells = ways.keySet();
        return new YardReach(ways, !cells.isEmpty() && cells.size() < MOST && closed(ground, cells, min, max));
    }

    Set<Cell> cells() { return ways.keySet(); }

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

    /**
     * Places with a known way first, the best of them in front. The rest stays in the order it came.
     * @param rank what a place is worth, less being better, by how long the way there is. The foot of a pillar inside the wall can lie four blocks from one
     *             outside and fifty on foot
     */
    <T> List<T> order(List<T> places, Function<T, Cell> feet, ToDoubleBiFunction<T, Double> rank) {
        var out = new ArrayList<T>(places.size());
        var blind = new ArrayList<T>();
        for (var place : places) (ways.containsKey(feet.apply(place)) ? out : blind).add(place);
        out.sort(Comparator.comparingDouble(place -> rank.applyAsDouble(place, ways.get(feet.apply(place)).cost())));
        out.addAll(whole && blind.size() > BLIND ? blind.subList(0, BLIND) : blind);
        return out;
    }
}
