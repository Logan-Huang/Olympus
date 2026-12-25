package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What a player needs for a drawing with the whole bill in the pack: a yardstick for the crews, not a resident.
 * The ticks for walking, jumping, clicking and breaking are vanilla's and {@link HumanPaceProbe} measures them on a server.
 * How often a person turns, stops and looks is an estimate. docs/PLAYER_PACE.md says where each number comes from.
 */
final class PlayerPace {
    /** A held use key, from one block to the next. */
    static final int CLICK = 4;
    /** A cell on foot, a cell up on a pillar with the jump key held, a cell down through one's own earth with an iron shovel. */
    static final double WALK = 4.63;
    static final int UP = 10, DOWN = 9;
    /** Estimated: swing the view to another row, reach for another slot, and the look round after each stretch of a row. */
    static final int TURN = 5, SLOT = 2, STOP = 10;
    /** Cells of a row that are laid from one place, and the rise that needs no pillar because the last course carries the player. */
    static final int STRETCH = 6, CLIMB = 4;
    /** Preview pictures of three unhurried players, blocks per 1,000 ticks while they lay. */
    static final int CALM_LOW = 15, CALM_HIGH = 25;

    private PlayerPace() {}

    /** A straight run of one material in one course. */
    private record Row(int blocks) {}

    /**
     * Ticks from the first block to the last for so many players, who share every course by rows and begin the next one
     * together. That is the slowest way to share a house, so a real team is rather faster than this.
     */
    static int ticks(Map<BlockPos, String> blocks, int players) {
        double all = 0;
        int climbed = 0;
        var courses = new TreeMap<Integer, List<BlockPos>>();
        blocks.forEach((at, id) -> { if (TwinPlans.target(id)) courses.computeIfAbsent(at.getY(), y -> new ArrayList<>()).add(at); });
        for (var course : courses.entrySet()) {
            var hands = new double[players];
            var rows = rows(course.getValue(), blocks);
            rows.sort(Comparator.comparingDouble(PlayerPace::cost).reversed());
            for (var row : rows) {
                int free = 0;
                for (int i = 1; i < players; i++) if (hands[i] < hands[free]) free = i;
                hands[free] += cost(row);
            }
            all += Arrays.stream(hands).max().orElse(0);
            // Everybody goes up once for every four courses and comes down once at the end of that.
            if (course.getKey() / CLIMB > climbed) {
                climbed = course.getKey() / CLIMB;
                all += CLIMB * (UP + DOWN);
            }
        }
        return (int) Math.ceil(all);
    }

    private static double cost(Row row) {
        // Laying and walking go on together. The slower of the two counts.
        return SLOT + TURN + Math.max(row.blocks * CLICK, (row.blocks - 1) * WALK) + (row.blocks - 1) / STRETCH * STOP + 2 * WALK;
    }

    /** The longest straight runs first, each cell once. */
    private static List<Row> rows(List<BlockPos> cells, Map<BlockPos, String> blocks) {
        var left = new HashSet<>(cells);
        var rows = new ArrayList<Row>();
        var order = new ArrayList<>(cells);
        order.sort(Comparator.<BlockPos>comparingInt(BlockPos::getZ).thenComparingInt(BlockPos::getX));
        for (var at : order) {
            if (!left.contains(at)) continue;
            var item = TwinPlans.id(blocks.get(at));
            var east = run(at, 1, 0, item, left, blocks);
            var south = run(at, 0, 1, item, left, blocks);
            var run = east.size() >= south.size() ? east : south;
            run.forEach(left::remove);
            rows.add(new Row(run.size()));
        }
        return rows;
    }

    private static List<BlockPos> run(BlockPos from, int dx, int dz, String item, HashSet<BlockPos> left, Map<BlockPos, String> blocks) {
        var run = new ArrayList<BlockPos>();
        for (var at = from; left.contains(at) && TwinPlans.id(blocks.get(at)).equals(item); at = at.offset(dx, 0, dz)) run.add(at);
        return run;
    }

    /** One line for a scene: the crew beside one player and a team of the same size. */
    static String line(Map<BlockPos, String> blocks, int crew, double pace) {
        long count = blocks.values().stream().filter(TwinPlans::target).count();
        double one = 1000.0 * count / ticks(blocks, 1), team = 1000.0 * count / ticks(blocks, crew);
        return String.format(java.util.Locale.ROOT, "crew=%d per1000=%.0f onePlayer=%.0f sameNumberOfPlayers=%.0f calmPlayer=%d-%d crewOfPlayers%%=%.0f",
                crew, pace, one, team, CALM_LOW, CALM_HIGH, 100 * pace / team);
    }
}
