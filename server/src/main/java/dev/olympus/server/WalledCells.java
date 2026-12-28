package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Cells of a drawing with finished solid blocks on all six sides that nobody has ever seen, as in the wall behind a beam of a house that
 * stood before the crew came. No place shows whether something is in there, and nobody could lay anything there without taking the wall
 * apart. They are no work for the crew: somebody sawed up the last logs of a house for a pickaxe, for one stone in a corner of the floor
 * that stood. They count neither as laid nor as seen, and the order says where they are. Pure, unit tested.
 *
 * Open: when a blast lays one bare in a finished house, the repair builds what the blast took. A place that was always empty stays so.
 */
final class WalledCells {
    interface Walls {
        /**
         * A finished block of the house that covers this side, see {@link #covers}, and that somebody of the crew has seen. No guess counts. Under the lowest
         * layer of a house on the ground it may be the ground, which nobody sees in any house, as long as nobody has seen a hole there.
         */
        boolean verified(Cell cell);
    }

    /** The same for several cells side by side. */
    interface Sides {
        /** As {@link Walls#verified} for the block at this side of the cell. */
        boolean verified(Cell cell, Cell side);
        /** A cell of the drawing that nobody has seen, either. */
        boolean dark(Cell cell);
    }

    /** @param closed every side that leads out of them is a verified wall */
    record Group(List<Cell> cells, boolean closed) {}

    /** So many side by side are left alone at most. More of them stay open work, and the order says so. */
    static final int GROUP = 32;
    /** Where the search for the rest of a group ends. */
    private static final int SEARCH = 256;
    /** More than this many are only counted. */
    static final int NAMED = 64;
    private static final int PLACES = 3;

    private final BitSet cells = new BitSet();
    private int cursor;

    /** Whether there is a verified wall on every side of the cell. Six questions. */
    static boolean shut(Cell cell, Walls walls) {
        return walls.verified(cell.offset(0, -1, 0)) && walls.verified(cell.offset(0, 1, 0)) && walls.verified(cell.offset(1, 0, 0))
                && walls.verified(cell.offset(-1, 0, 0)) && walls.verified(cell.offset(0, 0, 1)) && walls.verified(cell.offset(0, 0, -1));
    }

    /**
     * This cell with all unseen ones next to it. Such rows lie under the walls of most houses, and none of them can ever be the seen
     * neighbour of another. Inside the group nobody knows anything, all round it somebody has seen a wall. Six questions for each cell.
     */
    static Group group(Cell from, Sides sides) {
        var cells = new LinkedHashSet<Cell>(List.of(from));
        var queue = new ArrayDeque<Cell>(cells);
        boolean closed = true;
        while (!queue.isEmpty()) {
            var cell = queue.poll();
            for (var side : List.of(cell.offset(0, -1, 0), cell.offset(0, 1, 0), cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 0, 1), cell.offset(0, 0, -1))) {
                if (cells.contains(side) || sides.verified(cell, side)) continue;
                if (!sides.dark(side) || cells.size() == SEARCH) closed = false;
                else {
                    cells.add(side);
                    queue.add(side);
                }
            }
        }
        return new Group(List.copyOf(cells), closed);
    }

    /** Whether this block covers the whole side of its neighbour, with nothing to see through. The back of a step does, its front does not. */
    static boolean covers(BlockState state, Direction neighbour) {
        return state.canOcclude() && state.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, neighbour);
    }

    void add(int target) { cells.set(target); }
    boolean has(int target) { return cells.get(target); }
    int count() { return cells.cardinality(); }

    /**
     * One with a side that is open again, and all that lie side by side with it. From then on they are cells that nobody has seen, like
     * any other. Asks for this many, in turn. Empty when none is open.
     * @param beside the targets at the sides of a target
     */
    List<Integer> opened(int most, IntPredicate shut, IntFunction<int[]> beside) {
        for (int k = Math.min(most, cells.cardinality()); k > 0; k--) {
            int at = cells.nextSetBit(cursor);
            if (at < 0) at = cells.nextSetBit(0);
            cursor = at + 1;
            if (shut.test(at)) continue;
            cells.clear(at);
            var out = new ArrayList<>(List.of(at));
            for (int i = 0; i < out.size(); i++) for (int t : beside.apply(out.get(i))) if (t >= 0 && cells.get(t)) {
                cells.clear(t);
                out.add(t);
            }
            return out;
        }
        return List.of();
    }

    /** The blocks that somebody has seen or laid, out of those with no work left. Only these go on a receipt. */
    BitSet seen(BitSet done) {
        var out = (BitSet) done.clone();
        out.andNot(cells);
        return out;
    }

    /** The same about too many cells side by side. Their blocks are still missing as far as anybody knows. Empty when there are none. */
    static String told(int count, String place) {
        return count == 0 ? "" : " " + count + " blocks side by side, " + place + ", are covered on every side. Nobody can check or lay them, so they stay open.";
    }

    /** Where in the house a cell is, in a player's words. North is where z is smallest. */
    static String place(int x, int y, int z, int width, int length) {
        String ns = z * 3 < length ? "north" : z * 3 >= length * 2 ? "south" : "", ew = x * 3 < width ? "west" : x * 3 >= width * 2 ? "east" : "";
        return (y == 0 ? "floor" : "wall") + (ns.isEmpty() && ew.isEmpty() ? " in the middle" : ns.isEmpty() || ew.isEmpty() ? " on the " + ns + ew + " side" : " in the " + ns + ew + " corner");
    }

    /**
     * For the player, with a space before it. Empty when there are none.
     * @param place where a target is, see {@link #place}
     */
    String told(IntFunction<String> place) {
        int count = count();
        if (count == 0) return "";
        var places = new LinkedHashMap<String, Integer>();
        if (count <= NAMED) cells.stream().forEach(t -> places.merge(place.apply(t), 1, Integer::sum));
        String end = count == 1 ? " is covered on every side, so nobody can check it." : " are covered on every side, so nobody can check them.";
        if (places.isEmpty() || places.size() > PLACES) return " " + count + " blocks inside the house" + end;
        var parts = new java.util.ArrayList<String>();
        places.forEach((where, many) -> {
            int cut = where.indexOf(' ');
            parts.add((many == 1 ? "one " : many + " ") + where.substring(0, cut) + (many == 1 ? " block" : " blocks") + where.substring(cut));
        });
        String all = parts.size() == 1 ? parts.getFirst() : String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.getLast();
        return " " + Character.toUpperCase(all.charAt(0)) + all.substring(1) + end;
    }
}
