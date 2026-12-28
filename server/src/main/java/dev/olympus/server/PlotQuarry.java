package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The bank inside a plot is the first quarry of a house. It has to go anyway, it needs no shaft, and its stones fall beside the furnaces. At
 * five lodges of the 25th the rock of the plot came out between tick 3,200 and 5,200, when the bricks had waited for stones since 2,400.
 * Goes by what the crew has seen: under grass that stands high over the floor there is stone, one or two cells of earth down. On the plot of
 * seed 1 that was so in 32 of 33 columns, and in 31 of 92 under sand. Pure.
 */
final class PlotQuarry {
    enum Kind { GRASS, STONE, OTHER, NONE }

    /** Cells of soil that lie on the stone at most. */
    private static final int SOIL = 2;
    /** Columns without a stone after which nobody hopes for more, if there were not as many with one. */
    private static final int DRY = 4;
    /** Stones that a column is expected to give at most. */
    private static final int EXPECTED = 3;
    /** What two people get out in 1,200 ticks: 28 for each cut with a wooden pickaxe and 15 for the way. */
    static final int SOON = 55;
    /** The soil on a column takes as long as a walk of so many blocks. */
    private static final int COVER = 8;
    /** Layers over the floor that are looked at. */
    private static final int HIGHEST = 62;

    /** What is seen of a column, one bit for each cell over the floor. */
    private static final class Column {
        final int x, z;
        long stone, other;
        boolean grass;

        Column(int x, int z) {
            this.x = x;
            this.z = z;
        }

        int height() { return Long.SIZE - Long.numberOfLeadingZeros(stone | other); }

        /** Seen stones with no more than a little soil on them. */
        int stones() {
            int count = 0;
            for (long rest = stone; rest != 0; rest &= rest - 1)
                if (Long.bitCount(other >>> Long.numberOfTrailingZeros(rest)) <= SOIL) count++;
            return count;
        }
    }

    private final int floor, west, north, width, length;
    private final Map<Long, Column> columns = new HashMap<>();
    /** Height of the grass of a column when it was seen first, and the columns that had a stone. */
    private final Map<Long, Integer> grown = new HashMap<>();
    private final Set<Long> rocky = new HashSet<>();
    private boolean hopeful;

    PlotQuarry(BlockPos origin, int width, int length) {
        floor = origin.getY();
        west = origin.getX();
        north = origin.getZ();
        this.width = width;
        this.length = length;
    }

    /** Takes in the plot as the crew sees it now. One pass over at most {@link GroundCut#MOST} cells, and one over the columns. */
    void look(Collection<BlockPos> ground, Function<BlockPos, Kind> kind) {
        columns.clear();
        var tops = new HashMap<Long, Integer>();
        int looked = 0;
        for (var pos : ground) {
            if (looked++ >= GroundCut.MOST) break;
            int up = pos.getY() - floor;
            if (up < 0 || up > HIGHEST || !inside(pos.getX(), pos.getZ())) continue;
            var is = kind.apply(pos);
            if (is == Kind.NONE) continue;
            long key = key(pos.getX(), pos.getZ());
            var column = columns.computeIfAbsent(key, k -> new Column(pos.getX(), pos.getZ()));
            if (is == Kind.STONE) {
                column.stone |= 1L << up;
                rocky.add(key);
            } else column.other |= 1L << up;
            if (up >= tops.getOrDefault(key, -1)) {
                tops.put(key, up);
                column.grass = is == Kind.GRASS;
            }
        }
        for (var column : columns.values()) if (column.grass && column.height() > SOIL) grown.putIfAbsent(key(column.x, column.z), column.height());
        int dry = 0;
        for (var was : grown.entrySet()) {
            var column = columns.get(was.getKey());
            if (!rocky.contains(was.getKey()) && was.getValue() - (column == null ? 0 : column.height()) > SOIL) dry++;
        }
        hopeful = dry < DRY + rocky.size();
    }

    /** Stones that lie open or under a little soil, as many as come out soon. */
    int stones() {
        int count = 0;
        for (var column : columns.values()) if (leads(column)) count += column.stones();
        return Math.min(SOON, count);
    }

    /** Stones that nobody has seen yet, to go by the grass. */
    int hopes() {
        int count = 0;
        for (var column : columns.values()) if (leads(column)) count += hoped(column);
        return count;
    }

    private int hoped(Column column) {
        var was = grown.get(key(column.x, column.z));
        if (!hopeful || was == null || column.stone != 0 || rocky.contains(key(column.x, column.z))) return 0;
        int soil = Math.max(0, SOIL - (was - column.height()));
        return Math.clamp(column.height() - soil, 0, EXPECTED);
    }

    /** This cell is the top of a column with stone in it, and nobody falls into a hole when it goes. */
    boolean open(BlockPos pos) {
        var column = top(pos);
        return column != null && leads(column) && column.stones() + hoped(column) > 0;
    }

    /** The soil that has to go before the stone under it. */
    boolean covers(BlockPos pos) { return open(pos) && (top(pos).stone >>> (pos.getY() - floor) & 1) == 0; }

    /** The soil to begin with for somebody who stands at {@code here}, or null: the shortest time for each stone. One pass over the columns. */
    BlockPos next(BlockPos here, Predicate<BlockPos> barred) {
        BlockPos best = null;
        double least = Double.MAX_VALUE;
        for (var column : columns.values()) {
            var pos = new BlockPos(column.x, floor + column.height() - 1, column.z);
            if (!covers(pos)) continue;
            double score = (Math.sqrt(pos.distSqr(here)) + COVER) / (column.stones() + hoped(column));
            if (score >= least || barred.test(pos)) continue;
            least = score;
            best = pos;
        }
        return best;
    }

    private Column top(BlockPos pos) {
        var column = columns.get(key(pos.getX(), pos.getZ()));
        return column != null && pos.getY() - floor == column.height() - 1 ? column : null;
    }

    /** Whoever stands there after the cut gets out again with one step up, to a side inside the plot. */
    private boolean leads(Column column) {
        int feet = column.height() - 1;
        return height(column.x + 1, column.z) <= feet + 1 || height(column.x - 1, column.z) <= feet + 1
                || height(column.x, column.z + 1) <= feet + 1 || height(column.x, column.z - 1) <= feet + 1;
    }

    /** What is not on the list has gone, or it is as low as the floor. Nobody knows how high it is beside the plot. */
    private int height(int x, int z) {
        if (!inside(x, z)) return Integer.MAX_VALUE;
        var column = columns.get(key(x, z));
        return column == null ? 0 : column.height();
    }

    private boolean inside(int x, int z) { return x >= west && z >= north && x < west + width && z < north + length; }

    private static long key(int x, int z) { return BlockPos.asLong(x, 0, z); }
}
