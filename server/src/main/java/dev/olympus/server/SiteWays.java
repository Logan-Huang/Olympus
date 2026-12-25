package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Where one builder can get to from where it stands, how, and what that takes. On foot, or after taking down its own pillar,
 * or over one new pillar beside the house onto a wall, a floor or a roof that no way leads to yet. A roof is one long stair:
 * whoever has climbed up to the eaves once walks all over it, and needs no pillar for every few blocks of it.
 *
 * <p>Pure: the world is read through {@link Ground}. One look goes over no more than {@link #GROUND} places below and
 * {@link #ABOVE} above, and tries {@link #BOARDS} columns for a pillar.
 */
final class SiteWays {
    static final int GROUND = 1500, ABOVE = 700, BOARDS = 160;
    /** Down to the floor under the deepest step that {@link SchematicRoute} takes. */
    private static final int DROP = 5;
    /** A way up pays for more than the first place on it. */
    private static final int SHARED = 3;

    /** What the crew has built. */
    interface House {
        /** Feet on top of the highest standing block of this column of the plan, or {@link Integer#MIN_VALUE}. */
        int top(int x, int z);
        /** Known empty room with nothing planned, for a pillar or the body on it. */
        boolean room(int x, int y, int z);
    }

    /**
     * @param ticks for the whole way
     * @param climb the highest pillar that may be raised at its end
     * @param down take down the own pillar first
     * @param board foot and top of a new pillar to step off from, or null
     */
    record Way(double ticks, int climb, boolean down, Cell[] board) {}

    private final Map<Cell, Way> ways = new HashMap<>();
    /** The lowest place in every square of four by four, and the ticks to the nearest one. */
    private final Map<Long, Integer> lowest = new HashMap<>();
    private final Map<Long, Double> soonest = new HashMap<>();
    private boolean whole;

    /** How many places it comes to. */
    int places() { return ways.size(); }

    /** The search came to an end. What is not in it cannot be reached. */
    boolean whole() { return whole; }

    /** No way on foot leads out of a few places around this one, as on a ledge or between water and a bank. */
    boolean pocket(int x, int y, int z, int most) { return whole && places() <= most && to(x, y, z) != null; }

    /**
     * Whether the way really ends round these few places, or has nobody looked further yet? One look round takes 75 ticks. On the first
     * ones of a house in an open field a builder knew six places, nobody counted on its pack, and a mate sawed seven logs of the house
     * into boards that were in there. Goes over one place more than {@code most}, and at each of them over seven cells on four sides.
     */
    static boolean closed(Ground ground, Cell here, double standing, int most, Cell min, Cell max) {
        var places = SchematicRoute.reach(ground, Map.of(here, 0.0), standing, min, max, most + 1, false).keySet();
        return places.size() <= most && places.stream().noneMatch(at -> unseen(ground, at));
    }

    /** A step from here may lead somewhere that nobody has seen. */
    private static boolean unseen(Ground ground, Cell at) {
        for (int[] side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            var feet = at.offset(side[0], 0, side[1]);
            var head = feet.offset(0, 1, 0);
            if (!ground.known(head)) return true;
            if (!ground.clear(head)) continue;
            if (!ground.known(feet)) return true;
            if (!ground.clear(feet)) {
                if (!ground.known(head.offset(0, 1, 0))) return true;
                continue;
            }
            for (int down = 1; down <= DROP; down++) {
                var below = feet.offset(0, -down, 0);
                if (!ground.known(below)) return true;
                if (!ground.clear(below)) break;
            }
        }
        return false;
    }

    /** Whether any place to get to is beside this block, or below it for a pillar. A yes is no promise, a no is final when
     * the search was a whole one: up on a roof with no way down there is nothing to do at the door. */
    boolean near(int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var low = lowest.get(square((x >> 2) + dx, (z >> 2) + dz));
            if (low != null && low <= y + 3) return true;
        }
        return false;
    }

    /** Blocks on foot to the square of four by four around this column, or to the nearest one beside it. NaN with no way. */
    double blocks(int x, int z) {
        var there = soonest.get(square(x >> 2, z >> 2));
        if (there != null) return there / StationPlan.WALK;
        double least = Double.POSITIVE_INFINITY;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            least = Math.min(least, soonest.getOrDefault(square((x >> 2) + dx, (z >> 2) + dz), Double.POSITIVE_INFINITY));
        return least < Double.POSITIVE_INFINITY ? least / StationPlan.WALK + 4 : Double.NaN;
    }

    private static long square(int x, int z) { return (long) x << 32 | z & 0xffffffffL; }

    private SiteWays done(int found, int limit) {
        whole = found < limit;
        ways.forEach((at, way) -> {
            lowest.merge(square(at.x() >> 2, at.z() >> 2), at.y(), Math::min);
            soonest.merge(square(at.x() >> 2, at.z() >> 2), way.ticks, Math::min);
        });
        return this;
    }

    Way to(int x, int y, int z) { return ways.get(new Cell(x, y, z)); }

    /** From the ground, or from a floor of the house, with material for a pillar of this height. */
    static SiteWays walking(Ground ground, House house, Cell here, double standing, int climb, Cell min, Cell max) {
        var out = new SiteWays();
        var near = SchematicRoute.reach(ground, Map.of(here, 0.0), standing, min, max, GROUND, false);
        near.forEach((feet, reach) -> out.ways.put(feet, new Way(StationPlan.WALK * reach.cost(), climb, false, null)));
        out.boards(ground, house, near, climb, min, max);
        return out.done(near.size(), GROUND);
    }

    /** From its own pillar, or from the part of the house it has stepped onto from there. */
    static SiteWays perched(Ground ground, Cell here, double standing, Cell foot, Cell top, int climb, Cell min, Cell max) {
        var out = new SiteWays();
        // Never down a drop: the builder has to come back to its pillar.
        var level = SchematicRoute.reach(ground, Map.of(here, 0.0), standing, min, max, ABOVE, true);
        level.forEach((feet, reach) -> out.ways.put(feet, new Way(StationPlan.WALK * reach.cost(), feet.equals(top) ? climb : 0, false, null)));
        double down = StationPlan.WALK * (level.containsKey(top) ? level.get(top).cost() : 10) + StationPlan.DOWN * (top.y() - foot.y());
        var below = SchematicRoute.reach(ground, Map.of(foot, 0.0), foot.y(), min, max, GROUND, false);
        below.forEach((feet, reach) -> out.ways.putIfAbsent(feet, new Way(down + StationPlan.WALK * reach.cost(), climb, true, null)));
        return out.done(below.size(), GROUND);
    }

    private void boards(Ground ground, House house, Map<Cell, SchematicRoute.Reach> near, int climb, Cell min, Cell max) {
        if (climb < 2) return;
        var landings = new HashMap<Cell, Double>();
        var from = new HashMap<Cell, Cell[]>();
        int tried = 0;
        for (var entry : near.entrySet()) {
            var foot = entry.getKey();
            for (int[] side : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int x = foot.x() + side[0], z = foot.z() + side[1], y = house.top(x, z), height = y - foot.y();
                if (height < 2 || height > climb || tried >= BOARDS) continue;
                var landing = new Cell(x, y, z);
                double cost = entry.getValue().cost() + (StationPlan.SETTLE + (StationPlan.UP + StationPlan.DOWN) * height) / StationPlan.WALK / SHARED;
                if (near.containsKey(landing) || cost >= landings.getOrDefault(landing, Double.MAX_VALUE)
                        // Under a roof the way up ends at the first look.
                        || !house.room(foot.x(), y + 1, foot.z()) || !house.room(foot.x(), y, foot.z())) continue;
                tried++;
                boolean free = true;
                // The foot as well: a deep drift is footing, but no block goes into it.
                for (int h = y - 1; h >= foot.y() && free; h--) free = house.room(foot.x(), h, foot.z());
                if (!free) continue;
                landings.put(landing, cost);
                from.put(landing, new Cell[]{foot, foot.offset(0, height, 0)});
            }
        }
        if (landings.isEmpty()) return;
        // Nobody sees the top of a roof from below. What the crew has laid there itself is known all the same.
        var above = new Ground() {
            @Override public double stand(Cell feet) {
                return !ground.known(feet) && feet.y() == house.top(feet.x(), feet.z()) ? feet.y() : ground.stand(feet);
            }
            @Override public boolean clear(Cell cell) {
                return !ground.known(cell) && cell.y() >= house.top(cell.x(), cell.z()) || ground.clear(cell);
            }
            @Override public boolean known(Cell cell) { return ground.known(cell); }
        };
        SchematicRoute.reach(above, landings, Double.NaN, min, max, ABOVE, true).forEach((feet, reach) ->
                ways.putIfAbsent(feet, new Way(StationPlan.WALK * reach.cost(), 0, false, from.get(reach.start()))));
    }

    /** For the log and the tests. */
    List<Cell> boarded() { return ways.entrySet().stream().filter(e -> e.getValue().board() != null).map(Map.Entry::getKey).toList(); }
}
