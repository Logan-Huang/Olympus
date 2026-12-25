package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * How a player crafts by the stack: pick up a stack of each ingredient, drag it over its cells of the grid, and take the
 * results. Pure, unit tested.
 *
 * @param lays one drag for each ingredient
 * @param runs of the recipe that these stacks pay for, never more than wanted
 * @param all whether the grid holds exactly those, so that one shift-click takes everything
 */
record CraftSpread(List<Lay> lays, int runs, boolean all) {
    /** @param from inventory slot of the stack, @param cells of the recipe that it goes over, @param each pieces in every cell */
    record Lay(int from, List<Integer> cells, int each) {}

    private static final int STACK = 64;

    /**
     * Null when the pack holds too little of an ingredient in one place. Then the pieces go in one by one.
     * @param full no slot is free, so only stacks that go in as a whole make room for what comes out
     */
    static CraftSpread of(List<String> inputs, int yield, int wanted, List<Stack> pack, boolean full) {
        wanted = Math.min(wanted, STACK / yield);
        var cells = new LinkedHashMap<String, List<Integer>>();
        for (int i = 0; i < inputs.size(); i++) if (!inputs.get(i).isEmpty())
            cells.computeIfAbsent(inputs.get(i), id -> new ArrayList<>()).add(i);
        var lays = new ArrayList<Lay>();
        int least = Integer.MAX_VALUE;
        for (var e : cells.entrySet()) {
            // Buckets and bottles come back out of the grid. That is a job for single clicks.
            if (e.getKey().contains("bucket") || e.getKey().contains("bottle")) return null;
            int from = -1, best = 0;
            for (int i = 0; i < pack.size(); i++) {
                if (!pack.get(i).id().equals(e.getKey())) continue;
                int each = pack.get(i).count() / e.getValue().size();
                if (full && (each > wanted || pack.get(i).count() % e.getValue().size() != 0)) continue;
                // The smallest stack that is enough, or else the largest.
                if (from < 0 || (best < wanted ? each > best : each >= wanted && each < best)) { from = i; best = each; }
            }
            if (best < 1) return null;
            lays.add(new Lay(from, List.copyOf(e.getValue()), best));
            least = Math.min(least, best);
        }
        int runs = Math.min(wanted, least);
        return lays.isEmpty() || runs < 2 ? null : new CraftSpread(List.copyOf(lays), runs, runs == least);
    }
}
