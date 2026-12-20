package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.CraftPlan.Stack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finish both wings from inside out. The outer roof access and veranda lamps wait for the full kit. */
final class GalleryFrame {
    record Section(int column, List<Block> cells, HouseTimber kit, int logsMissing, String missingSpecies,
                   Set<Block> panes) {}

    private final BuildLayout layout;
    private final Set<Block> paid;
    private final Set<Integer> needsClimb = new HashSet<>();

    GalleryFrame(BuildLayout layout, Set<Block> receipts) {
        this.layout = layout;
        this.paid = new HashSet<>(receipts);
        for (int side : List.of(1, 2)) {
            int edge = layout.columns(side).getLast();
            if (layout.lower(edge, Set.of()).stream().anyMatch(b -> b.z() == 0 && b.y() == 0 && paid(b))
                    && layout.upper(side).stream().anyMatch(b -> !paid(b))) needsClimb.add(side);
        }
    }

    private static List<Integer> columns(BuildLayout layout, int side) {
        // Only the last column has the step-up posts used to climb onto the roof.
        var wing = layout.columns(side);
        return wing.subList(0, wing.size() - 1);
    }

    private static List<Block> cells(BuildLayout layout, int column) {
        // The final count of veranda lamps depends on who can bring a torch.
        return layout.lower(column, Set.of(column));
    }

    /** In each wing allow only the exact sequence BuildRow could have clicked, including a mid-row stop. */
    static boolean valid(BuildLayout layout, Set<Block> center, Set<Block> done) {
        if (!done.containsAll(center)) return false;
        int count = center.size();
        for (int side = 1; side <= 2; ++side) {
            boolean gap = false;
            for (int column : columns(layout, side)) {
                for (var b : cells(layout, column)) {
                    if (!done.contains(layout.world(b))) gap = true;
                    else if (gap) return false;
                    else count++;
                }
            }
        }
        return count == done.size();
    }

    boolean paid(Block local) { return paid.contains(layout.world(local)); }
    Set<Block> receipts() { return Set.copyOf(paid); }

    boolean climb(int side) { return needsClimb.contains(side); }

    /** A Studio plinth can carry the two upright timbers above it. All three
     * faces still have to match the receipts and support each rung in-world. */
    static boolean ladderBacking(List<Block> posts) {
        if (posts.size() != 3) return false;
        for (int y = 0; y < 3; y++) {
            var b = posts.get(y);
            if (b.y() != y || b.z() != 0 || b.x() != posts.getFirst().x()) return false;
            if (b.role() == Blueprint.Role.POST && HouseEnvelope.log(b.item())) continue;
            if (y != 0 || b.role() != Blueprint.Role.WALL || !(HouseEnvelope.family(b.item(), "_planks")
                    || StudioPalette.solid(b.item()))) return false;
        }
        return true;
    }

    void credit(int side, Map<String, Integer> cost) {
        if (side == 0) return;
        for (int column : layout.columns(side)) {
            for (var cell : cells(layout, column)) if (paid(cell)) cost.merge(cell.item(), -1, Integer::sum);
        }
        if (climb(side)) {
            for (var cell : layout.upper(side)) if (paid(cell)) cost.merge(cell.item(), -1, Integer::sum);
            cost.merge("ladder", 3, Integer::sum);
        }
    }

    Section next(int side, List<Stack> stock) { return next(side, stock, false); }

    Section next(int side, List<Stack> stock, boolean otherShort) {
        return next(side, stock, otherShort, Map.of());
    }

    Section next(int side, List<Stack> stock, boolean otherShort, Map<Block,String> finishes) {
        if (side == 0 || stock.stream().filter(s -> s.count() == 0).count() < 4) return null;
        var cost = new HashMap<>(layout.cost(side));
        credit(side, cost);
        // A nearly complete load is quicker to finish normally. Do not interrupt a small courier job.
        var full = layout.reserve(cost, stock, false);
        int logsMissing = full.logs();
        if (!otherShort && logsMissing < 12) return null;
        if (stock.stream().anyMatch(s -> s.id().equals("bamboo_block"))) return null;
        for (int column : columns(layout, side)) {
            var remaining = cells(layout, column).stream().filter(b -> !paid(b)).toList();
            if (remaining.isEmpty()) continue;
            var held = GalleryRoof.counts(stock);
            // Build a complete vertical stack even on a short load. Stop before an unaffordable
            // stack so that the next approach still has an open stance and a visible support.
            for (int end = remaining.size(); end > 0; --end) {
                if (end < remaining.size() && (end < 3 || remaining.get(end - 1).z() == remaining.get(end).z())) continue;
                var prefix = remaining.subList(0, end);
                cost.clear();
                for (var cell : prefix) cost.merge(cell.item(), 1, Integer::sum);
                // A funded prefix may use only its own specified glass and masonry.
                if (cost.entrySet().stream().anyMatch(e -> StudioMasonry.finish(e.getKey())
                        && held.getOrDefault(e.getKey(), 0) < e.getValue())) continue;
                if (!layout.lockedWood() && HouseTimber.recipes(cost, stock, "_fence", 3) != 0)
                    cost.merge("oak_log", 1, Integer::sum);
                var kit = layout.reserve(cost, stock, false);
                if (kit.logs() == 0) return new Section(column, List.copyOf(prefix), kit, logsMissing,
                        full.exact() == null ? null : full.exact().missing(), Set.of());
            }
            return null;
        }
        return null;
    }

    void verify(Block local, Block actual) {
        var expected = layout.world(local);
        if (actual.x() != expected.x() || actual.y() != expected.y() || actual.z() != expected.z()
                || expected.role() != actual.role() || !paid.add(expected))
            throw new IllegalStateException("Gallery frame receipt mismatch");
    }
}
