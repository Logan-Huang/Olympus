package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Pure enchanting arithmetic: where bookshelves go around a table, which offer to pay for and which
 * carried piece is worth enchanting. Offsets use a local frame. Forward points from the entrance to the table.
 */
final class EnchantPlan {
    private EnchantPlan() {}

    /** Vanilla counts at most fifteen shelves. */
    static final int MAX_SHELVES = 15;

    /** A cell relative to the table: {@code right} along the clockwise side, {@code forward} away from the entrance. */
    record Offset(int right, int forward) {
        static Offset of(int right, int forward) { return new Offset(right, forward); }

        int ring() { return Math.max(Math.abs(right), Math.abs(forward)); }

        boolean corner() { return Math.abs(right) == 2 && Math.abs(forward) == 2; }

        /** World (dx, dz) for a forward unit vector (fx, fz). Clockwise of north is east. */
        int dx(int fx, int fz) { return right * -fz + forward * fx; }
        int dz(int fx, int fz) { return right * fx + forward * fz; }
    }

    /** The gap in the ring the worker walks through. */
    static final Offset ENTRANCE = new Offset(0, -2);
    /** Where the worker stands to place and use the table, between the entrance and the table. */
    static final Offset FRONT = new Offset(0, -1);

    /** Every cell of the five-by-five site, table first. */
    static List<Offset> site() {
        var cells = new ArrayList<Offset>();
        for (int forward = -2; forward <= 2; forward++) for (int right = -2; right <= 2; right++)
            cells.add(new Offset(right, forward));
        cells.sort(Comparator.comparingInt(Offset::ring));
        return List.copyOf(cells);
    }

    /**
     * Ring-two cells on the table's level, leaving the entrance open. The back row is chosen first, then
     * both sides toward the front. They are returned corners first: from the table cell a ray to a corner's
     * floor passes the seam of its two neighbors, so the corner goes down before them.
     */
    static List<Offset> shelves(int count) {
        if (count < 0) throw new IllegalArgumentException("Negative shelf count");
        var cells = new ArrayList<Offset>();
        for (int forward = 2; forward >= -2; forward--) for (int right = -2; right <= 2; right++) {
            var cell = new Offset(right, forward);
            if (cell.ring() == 2 && !cell.equals(ENTRANCE)) cells.add(cell);
        }
        cells.sort(Comparator.comparingInt((Offset cell) -> -cell.forward()).thenComparingInt(cell -> Math.abs(cell.right())));
        var chosen = new ArrayList<>(cells.subList(0, Math.min(count, cells.size())));
        chosen.sort(Comparator.comparing((Offset cell) -> !cell.corner()));
        return List.copyOf(chosen);
    }

    /** What is missing to craft an enchanting table. Empty when it can be made from the pack. */
    static String tableShortfall(int diamonds, int obsidian, int books, int paper, int cane, int leather) {
        var missing = new ArrayList<String>();
        if (diamonds < 2) missing.add((2 - diamonds) + (diamonds == 1 ? " more diamond" : " diamonds"));
        if (obsidian < 4) missing.add((4 - obsidian) + " more obsidian");
        if (books < 1) {
            int sheets = paper + cane / 3 * 3;
            if (leather < 1 && sheets < 3) missing.add("a book, or leather and three paper or sugar cane");
            else if (leather < 1) missing.add("a book, or leather for one");
            else if (sheets < 3) missing.add("a book, or three paper or sugar cane for one");
        }
        if (missing.isEmpty()) return "";
        return "need " + AlchemyPlan.list(missing) + " for an enchanting table";
    }

    /** Vanilla needs this cell clear to count a shelf: half the offset, truncated toward the table. */
    static Offset between(Offset shelf) {
        return new Offset(shelf.right() / 2, shelf.forward() / 2);
    }

    /** The best offer that can be paid for now: the highest slot whose requirement, level cost and lapis are covered. */
    static int choose(int[] costs, int[] clues, int levels, int lapis) {
        for (int slot = Math.min(costs.length, clues.length) - 1; slot >= 0; slot--) {
            int price = slot + 1;
            if (costs[slot] > 0 && clues[slot] >= 0 && levels >= Math.max(costs[slot], price) && lapis >= price)
                return slot;
        }
        return -1;
    }

    /** Why no offer could be paid for. Empty when one could. */
    static String shortfall(int[] costs, int[] clues, int levels, int lapis) {
        if (choose(costs, clues, levels, lapis) >= 0) return "";
        int cheapest = -1;
        for (int slot = 0; slot < Math.min(costs.length, clues.length); slot++)
            if (costs[slot] > 0 && clues[slot] >= 0) { cheapest = slot; break; }
        if (cheapest < 0) return "the table offers nothing for this piece";
        int requirement = Math.max(costs[cheapest], cheapest + 1);
        if (levels < requirement)
            return "need " + requirement + " experience levels for the cheapest offer, have " + levels
                    + ". Levels come from mining ore, smelting and fighting";
        return "need " + (cheapest + 1) + " lapis lazuli, have " + lapis;
    }

    private static final Map<String, Integer> TIERS = Map.ofEntries(Map.entry("netherite", 6), Map.entry("diamond", 5),
            Map.entry("iron", 4), Map.entry("chainmail", 3), Map.entry("copper", 3), Map.entry("turtle", 3),
            Map.entry("golden", 2), Map.entry("stone", 2), Map.entry("leather", 1), Map.entry("wooden", 1));
    private static final Map<String, Integer> KINDS = Map.of("sword", 6, "pickaxe", 5, "chestplate", 4,
            "leggings", 3, "helmet", 2, "boots", 1);

    /** Higher is more worth enchanting. Negative for anything that is not a sword, pick, armor piece or bow. */
    static int rank(String id) {
        if (id.equals("bow")) return 40;
        int cut = id.lastIndexOf('_');
        if (cut <= 0) return -1;
        Integer tier = TIERS.get(id.substring(0, cut));
        Integer kind = KINDS.get(id.substring(cut + 1));
        return tier == null || kind == null ? -1 : tier * 10 + kind;
    }

    /** A plain, unenchanted candidate the worker carries or wears. */
    record Piece(int slot, String id, boolean worn) {}

    /** The most valuable candidate. Ties go to a carried piece, then the earlier slot. */
    static Piece best(List<Piece> pieces) {
        Piece best = null;
        for (var piece : pieces) {
            if (rank(piece.id()) < 0) continue;
            if (best == null || rank(piece.id()) > rank(best.id())
                    || rank(piece.id()) == rank(best.id()) && best.worn() && !piece.worn()) best = piece;
        }
        return best;
    }
}
