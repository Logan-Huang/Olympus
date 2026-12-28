package dev.olympus.server;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * What one look at the next open cells of a house has found, for every plan of the supplies in the same tick. That look goes over 600 cells for a crew of 25, and each
 * of them did it anew. It counts until somebody has laid a block or a part of one. Whether a cell can be laid is asked once. Pure, unit tested.
 */
final class OpenBill {
    private record Cell(int target, String item, int units) {}

    private final IntPredicate open;
    private final List<Cell> front = new ArrayList<>();
    private final Map<String, Integer> soon = new HashMap<>(), stands = new HashMap<>();
    private final BitSet asked = new BitSet(), can = new BitSet();
    private int tick;
    private BitSet done;
    private Map<String, Integer> left;

    /** @param open whether a cell could be laid now. Costs a look at the world */
    OpenBill(IntPredicate open) { this.open = open; }

    /** Stands already, or nobody has looked yet. */
    void stands(String item, int units) { stands.merge(item, units, Integer::sum); }

    /** @param now it may be one of the next blocks, see {@link NextBlocks} */
    void due(int target, String item, int units, boolean now) {
        soon.merge(item, units, Integer::sum);
        if (now) front.add(new Cell(target, item, units));
    }

    /** The look is over. @param done cells that are laid, @param left pieces that the house still takes */
    OpenBill whole(int tick, BitSet done, Map<String, Integer> left) {
        this.tick = tick;
        this.done = (BitSet) done.clone();
        this.left = Map.copyOf(left);
        return this;
    }

    boolean holds(int tick, BitSet done, Map<String, Integer> left) { return this.done != null && tick == this.tick && done.equals(this.done) && left.equals(this.left); }

    /** The blocks that could be laid at this moment. @param here pieces at the site */
    Map<String, Integer> next(Map<String, Integer> here) {
        var next = new NextBlocks(here, this::can);
        for (var cell : front) next.offer(cell.target, cell.item, cell.units);
        return next.bill();
    }

    private boolean can(int target) {
        if (!asked.get(target)) {
            asked.set(target);
            can.set(target, open.test(target));
        }
        return can.get(target);
    }

    /** What the next courses take. */
    Map<String, Integer> soon() { return new HashMap<>(soon); }

    /** What the whole house still takes, without the cells that stand. */
    Map<String, Integer> all() {
        var all = new HashMap<>(left);
        stands.forEach((item, count) -> all.merge(item, -count, Integer::sum));
        all.values().removeIf(count -> count <= 0);
        return all;
    }
}
