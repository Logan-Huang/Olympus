package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Price only the differences the surveyor saw. All positions are local, looking into the door. */
final class GroundPlan {
    static final int MAX_RISE = 3;
    static final int MAX_WORK = 360;
    private final int[][] occupied;
    private final int planned;
    private final int limit;
    private int overlap;
    private int removed;

    GroundPlan(Blueprint local) {
        occupied = new int[local.width()][local.depth()];
        int placements = 0;
        for (var block : local.blocks()) {
            if (block.y() < 0) continue; // Foundation selected after survey, never part of the allowance.
            placements++;
            if (block.y() < MAX_RISE) occupied[block.x()][block.z()] |= 1 << block.y();
        }
        planned = placements;
        // Independent labor bound for yard, hollow rooms and dirt fills, even for sparse imports.
        limit = Math.min(MAX_WORK, Math.max(allowance(planned), (local.depth() + 3) * local.width() * 2));
    }

    static int allowance(int planned) { return planned * 3 / 10; }
    record Tile(int x, int z, String action, int height) {
        Tile(int x, int z, String action) { this(x, z, action, 1); }
    }
    record Dip(int x, int z, boolean timber, boolean soil) {}
    record Option(int cuts, int fills, int supports, int cost) {
        String method() {
            if (supports > 0) return cuts + fills > 0 ? "terrace" : "foundation";
            return cuts + fills > 0 ? "level" : "natural";
        }
    }
    record Decision(Option choice, List<Tile> tiles, int compared, int feasible, String facing,
                    int width, int depth, int entrance, int shift, boolean district, Option alternative,
                    int overlap, int planned) {}
    record Plan(Option choice, List<Tile> tiles, Option alternative, int overlap, int planned) {
        // Dips stay in affordability order. Both splits have passed the same soil, support and labor tests.
        Plan otherSplit() {
            if (alternative == null) return null;
            var result = new ArrayList<Tile>();
            int index = 0;
            for (var t : tiles) result.add(t.action().equals("cut") ? t :
                    new Tile(t.x(), t.z(), index++ < alternative.fills() ? "fill" : "timber"));
            return new Plan(alternative, List.copyOf(result), choice, overlap, planned);
        }

        Plan fit(Blueprint local) {
            var budget = new GroundPlan(local);
            for (var t : tiles) {
                if (t.action().equals("cut") && !budget.cut(t.x(), t.z(), t.height())) return null;
            }
            if (choice.fills() + choice.cuts() > budget.limit) return null;
            return new Plan(choice, tiles, alternative, budget.overlap, budget.planned);
        }
    }

    private final List<Tile> cuts = new ArrayList<>();
    private final List<Dip> dips = new ArrayList<>();
    private int requiredFill;
    private int requiredTimber;

    void reset() {
        cuts.clear();
        dips.clear();
        removed = overlap = requiredFill = requiredTimber = 0;
    }

    boolean cut(int x, int z, int height) {
        if (height < 1 || height > MAX_RISE) return false;
        // Count actual item placements, not the rectangular envelope, work lanes or air
        // above a door. A three-high bank can intersect 0..3 placements in a column.
        if (z >= 0) overlap += Integer.bitCount(occupied[x][z] & ((1 << height) - 1));
        cuts.add(new Tile(x, z, "cut", height));
        removed += height;
        return overlap <= allowance(planned) && removed + requiredFill <= limit;
    }

    boolean dip(int x, int z, boolean timber, boolean soil) {
        if (!timber && !soil) return false;
        if (!timber) requiredFill++;
        if (!soil) requiredTimber++;
        dips.add(new Dip(x, z, timber, soil));
        return removed + requiredFill <= limit && requiredTimber <= HouseEnvelope.MAX_FILLS
                && removed + dips.size() <= limit + HouseEnvelope.MAX_FILLS;
    }

    // Compare every affordable split. Salvaged earth is cheaper than new boards.
    // Near the door and exposed corners we prefer keeping a continuous timber sill.
    Plan best(int dirt, int boards, int width, int depth) {
        if (overlap > allowance(planned)) return null;
        int minFill = Math.max(requiredFill, dips.size() - HouseEnvelope.MAX_FILLS);
        int maxFill = Math.min(Math.min(dirt + removed, limit - removed), dips.size() - requiredTimber);
        if (minFill > maxFill) return null;
        var ordered = new ArrayList<>(dips);
        ordered.sort(Comparator.comparingInt(dip -> !dip.timber() ? -2 : !dip.soil() ? 3 :
                dip.z() == 0 ? 2 : dip.x() == 0 || dip.x() == width - 1 || dip.z() == depth - 1 ? 1 : 0));
        Option best = null, alternative = null;
        for (int fills = minFill; fills <= maxFill; fills++) {
            int supports = dips.size() - fills;
            int score = removed * 5 + fills * 3 + supports * 3
                    + Math.max(0, supports - boards) + Math.max(0, fills - removed);
            for (int i = requiredFill; i < fills; i++) {
                var dip = ordered.get(i);
                if (dip.z() == 0) score += 3;
                else if (dip.x() == 0 || dip.x() == width - 1 || dip.z() == depth - 1) score++;
            }
            Option option = new Option(removed, fills, supports, score);
            if (best == null || score < best.cost()) {
                alternative = best;
                best = option;
            } else if (alternative == null || score < alternative.cost()) alternative = option;
        }
        var tiles = new ArrayList<>(cuts);
        for (int i = 0; i < ordered.size(); i++) {
            var dip = ordered.get(i);
            tiles.add(new Tile(dip.x(), dip.z(), i < best.fills() ? "fill" : "timber"));
        }
        return new Plan(best, List.copyOf(tiles), alternative, overlap, planned);
    }

    static int rank(Option option, int shift, int districtCost, boolean district) {
        if (districtCost == Townscape.REJECT) return Integer.MAX_VALUE;
        // Keep close to the crew on simple repairs. A clear opening is worth a short move
        // when the alternative is dismantling a hillside. In town the lane sets the axis.
        return districtCost + option.cost() + (district ? 0 : shift == 0 ? 0 : 8 + 2 * shift);
    }
}
