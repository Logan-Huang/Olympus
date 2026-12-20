package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.CraftPlan.Stack;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A quote for one carpenter. Missing materials are debts, never a new design. */
final class StudioMasonry {
    private static final String COBBLE = "cobblestone";
    private static final String BRICKS = "stone_bricks";
    private static final Set<String> PREFERRED = Set.of(COBBLE, BRICKS, "cobblestone_stairs",
            "cobblestone_slab", "stone_brick_stairs", "stone_brick_slab");

    private StudioMasonry() {}

    // The 7x7 Studio and legacy cottage can have the same footprint and cell count.
    // Only a Studio contract may add a new build-time floor.
    static boolean edition(String name) {
        return StudioHouses.STYLES.stream()
                .anyMatch(style -> (Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house").equals(name));
    }

    static boolean preferred(String item) { return PREFERRED.contains(item); }

    static boolean roofCut(Block b) {
        return b.role() == Blueprint.Role.ROOF && (b.item().endsWith("_stairs") || b.item().endsWith("_slab"));
    }

    static boolean finish(String id) { return id.equals("glass_pane") || material(id); }

    /** Read the approved cells themselves. Older saved timber cuts keep their material. */
    static Map<Block,String> assigned(Blueprint original, BuildLayout timber) {
        var local = new BuildLayout(original, false).local();
        record Cell(int x, int y, int z) {}
        var desired = new HashMap<Cell,String>();
        for (var b : local.blocks()) if (finish(b.item()))
            desired.put(new Cell(b.x(), b.y(), b.z()), b.item());
        var assigned = new HashMap<Block,String>();
        for (var b : timber.local().blocks()) {
            String material = desired.get(new Cell(b.x(), b.y(), b.z()));
            if (material != null) assigned.put(b, material);
        }
        return Map.copyOf(assigned);
    }

    static boolean material(String item) {
        if (item.contains(":") || item.isEmpty()) return false;
        if (item.endsWith("_stairs")) return !HouseEnvelope.family(item, "_stairs") && FramePalette.stair(item);
        if (item.endsWith("_slab")) return !HouseEnvelope.family(item, "_slab") && FramePalette.slab(item);
        return StudioPalette.solid(item);
    }

    private static String suffix(String id) {
        return id.endsWith("_stairs") ? "_stairs" : id.endsWith("_slab") ? "_slab" : "_planks";
    }

    /** Shape validation for loading old receipts. Never used to choose construction materials. */
    static boolean compatible(String planned, String item) {
        String shape = suffix(planned);
        return HouseEnvelope.family(item, shape) || shape.equals(suffix(item)) && material(item);
    }

    private record Course(String item, int y, int line) {}
    record Bid(Map<Block, String> cells, Map<String,Integer> crafts, int quarry, Map<String,Integer> needs) {}
    private record Conversion(String input, int count, int output) {}
    private static final Map<String,Conversion> CONVERSIONS = Map.of(
            BRICKS, new Conversion("stone", 4, 4),
            "glass_pane", new Conversion("glass", 6, 16),
            "sandstone", new Conversion("sand", 4, 1),
            "red_sandstone", new Conversion("red_sand", 4, 1));

    private static String raw(String item) {
        if (!GalleryRoof.tile(item)) return item;
        String prefix = item.substring(0, item.lastIndexOf('_'));
        return prefix.equals("stone_brick") ? BRICKS : prefix;
    }

    private record Stock(Map<String,Integer> held, boolean room) {
        int debt(Map<String,Integer> cost, String raw) {
            return cost.getOrDefault(raw, 0) + GalleryRoof.debit(cost, held, raw) - held.getOrDefault(raw, 0);
        }

        int batches(Map<String,Integer> cost, String raw) {
            return Math.ceilDiv(Math.max(0, debt(cost, raw)), CONVERSIONS.get(raw).output());
        }

        int missing(Map<String,Integer> cost, String raw) {
            int debt = debt(cost, raw);
            for (var recipe : CONVERSIONS.entrySet()) {
                if (recipe.getValue().input().equals(raw))
                    debt += batches(cost, recipe.getKey()) * recipe.getValue().count();
            }
            var conversion = CONVERSIONS.get(raw);
            if (room && conversion != null) {
                int free = held.getOrDefault(conversion.input(), 0) - cost.getOrDefault(conversion.input(), 0);
                debt -= Math.max(0, free / conversion.count()) * conversion.output();
            }
            return Math.max(0, debt);
        }
    }

    static Bid quote(Map<Block, String> preferred, List<Stack> inventory, boolean room) {
        var held = GalleryRoof.counts(inventory);
        var stock = new Stock(held, room);
        var courses = new LinkedHashMap<Course, List<Block>>();
        // Front before rear. Keep each sill, lintel or run of eaves continuous even on a tight budget.
        preferred.keySet().stream().sorted(Comparator.comparingInt(Block::y).thenComparingInt(Block::z)
                .thenComparingInt(Block::x)).forEach(b -> {
            String id = preferred.get(b);
            int line = b.role() == Blueprint.Role.ROOF ? b.x() : b.z();
            courses.computeIfAbsent(new Course(id, b.y(), line), ignored -> new java.util.ArrayList<>()).add(b);
        });
        var cells = new HashMap<Block, String>();
        var spent = new HashMap<String, Integer>();
        for (var entry : courses.entrySet()) {
            var blocks = entry.getValue();
            String id = entry.getKey().item();
            spent.merge(id, blocks.size(), Integer::sum);
            if (stock.missing(spent, raw(id)) == 0) {
                for (var b : blocks) cells.put(b, id);
            } else spent.merge(id, -blocks.size(), Integer::sum);
        }
        var crafts = new HashMap<String,Integer>();
        for (var id : CONVERSIONS.keySet()) {
            int batches = stock.batches(spent, id);
            if (batches > 0) crafts.put(id, batches);
        }
        var demand = new HashMap<String, Integer>();
        for (var id : preferred.values()) demand.merge(id, 1, Integer::sum);
        var needs = new HashMap<String, Integer>();
        demand.forEach((id, count) -> {
            String raw = raw(id);
            int debt = stock.missing(demand, raw);
            if (debt == 0) return;
            needs.merge(raw, debt, Math::max);
            if (GalleryRoof.tile(id) && count > held.getOrDefault(id, 0))
                needs.put(id, count - held.getOrDefault(id, 0));
            var conversion = CONVERSIONS.get(raw);
            if (conversion != null) {
                int inputs = stock.batches(demand, raw) * conversion.count() + demand.getOrDefault(conversion.input(), 0);
                int missing = inputs - held.getOrDefault(conversion.input(), 0);
                if (missing > 0) needs.merge(conversion.input(), missing, Math::max);
            }
        });
        int quarry = stock.missing(demand, COBBLE);
        return new Bid(Map.copyOf(cells), Map.copyOf(crafts), quarry, Map.copyOf(needs));
    }
}
