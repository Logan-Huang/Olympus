package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.CraftPlan.Stack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Both roofers bid from their own packs. One finished course always spans both sides. */
final class GalleryRoof {
    private static final List<String> ROCK = List.of("cobbled_deepslate", "cobblestone");
    private static final List<String> CUTS = List.of("cobblestone", "cobbled_deepslate", "stone_brick",
            "sandstone", "red_sandstone");
    private enum Coverage { SLOPES, VERGES, EAVES }

    private GalleryRoof() {}

    static boolean tile(String item) {
        return (item.endsWith("_stairs") || item.endsWith("_slab"))
                && CUTS.contains(item.substring(0, item.lastIndexOf('_')));
    }

    static boolean traditional(String item) {
        return tile(item) && ROCK.contains(item.substring(0, item.lastIndexOf('_')));
    }

    private static boolean include(Block b, Coverage scope, int width, int depth) {
        if (b.role() != Blueprint.Role.ROOF || b.y() <= 2 ||
                !(b.item().endsWith("_slab") || b.item().endsWith("_stairs"))) return false;
        int edge = Math.min(b.x(), width - 1 - b.x());
        // Finish the verge down to the eave at each gable, with a continuous cap between them.
        return scope == Coverage.SLOPES || edge == 1 || scope == Coverage.VERGES &&
                (b.z() == 0 || b.z() == depth - 1 || b.x() == width / 2);
    }

    /** A commissioned roof is a future bill. Only observed inventory can settle it. */
    static Map<Block, String> intent(BuildLayout layout, String rock, boolean full) {
        if (!ROCK.contains(rock) || layout.exact() || !layout.local().galleries() || layout.local().lodge())
            throw new IllegalArgumentException("Unsupported masonry plan");
        var result = new HashMap<Block, String>();
        for (int side : new int[]{1, 2}) {
            for (var b : layout.upper(side)) if (include(b, full ? Coverage.SLOPES : Coverage.EAVES,
                    layout.local().width(), layout.local().depth()))
                result.put(b, rock + (b.item().endsWith("_stairs") ? "_stairs" : "_slab"));
        }
        return Map.copyOf(result);
    }

    static int shortage(Map<Block, String> work, List<Integer> columns, List<Stack> stock, String rock) {
        var cost = new HashMap<String, Integer>();
        work.forEach((b, item) -> { if (columns.contains(b.x())) cost.merge(item, 1, Integer::sum); });
        return Math.max(0, debit(cost, stock, rock) - available(stock, rock));
    }

    static Map<Block, String> choose(BuildLayout layout, Map<Block, String> walls,
                                     List<Stack> west, List<Stack> east) {
        if (layout.exact() || !layout.local().galleries() || layout.local().lodge() && !layout.local().raised()) return Map.of();
        for (var scope : Coverage.values()) {
            for (var rock : ROCK) {
                var result = new HashMap<Block, String>();
                if (offer(layout, 1, walls, west, rock, scope, result)
                        && offer(layout, 2, walls, east, rock, scope, result)) return Map.copyOf(result);
            }
        }
        return Map.of();
    }

    private static boolean offer(BuildLayout layout, int worker, Map<Block, String> walls,
                                 List<Stack> stock, String rock, Coverage scope, Map<Block, String> result) {
        var columns = layout.columns(worker);
        int reserve = 8;
        for (var wall : walls.entrySet())
            if (columns.contains(wall.getKey().x()) && rock.equals(wall.getValue())) reserve++;
        var bill = new HashMap<String, Integer>();
        for (var b : layout.upper(worker)) if (include(b, scope, layout.local().width(), layout.local().depth())) {
            var tile = rock + (b.item().endsWith("_stairs") ? "_stairs" : "_slab");
            result.put(b, tile);
            bill.merge(tile, 1, Integer::sum);
        }
        return !bill.isEmpty() && available(stock, rock) >= reserve + debit(bill, stock, rock);
    }

    private static int available(List<Stack> stock, String id) {
        return stock.stream().filter(s -> id.equals(s.id())).mapToInt(Stack::count).sum();
    }

    private static int batches(String item, int needed, int have) {
        return Math.ceilDiv(Math.max(0, needed - have), item.endsWith("_stairs") ? 4 : 6);
    }

    static Map<String, Integer> recipes(Map<String, Integer> cost, List<Stack> stock) {
        var batches = new TreeMap<String, Integer>();
        cost.forEach((item, count) -> {
            if (tile(item)) {
                int due = batches(item, count, available(stock, item));
                if (due > 0) batches.put(item, due);
            }
        });
        return batches;
    }

    static int debit(Map<String, Integer> cost, List<Stack> stock, String rock) {
        return debit(cost, counts(stock), rock);
    }

    static Map<String, Integer> counts(List<Stack> stock) {
        var held = new HashMap<String,Integer>();
        for (var s : stock) held.merge(s.id(), s.count(), Integer::sum);
        return held;
    }

    // During a bid each course updates only one material. Do not rescan the bag or
    // reconstruct every other recipe while testing that course's affordability.
    static int debit(Map<String, Integer> cost, Map<String,Integer> held, String rock) {
        String base = rock.equals("stone_bricks") ? "stone_brick" : rock;
        if (!CUTS.contains(base)) return 0;
        String stairs = base + "_stairs", slabs = base + "_slab";
        return 6 * batches(stairs, cost.getOrDefault(stairs, 0), held.getOrDefault(stairs, 0))
                + 3 * batches(slabs, cost.getOrDefault(slabs, 0), held.getOrDefault(slabs, 0));
    }

    static boolean supplied(Map<String, Integer> cost, List<Stack> stock) {
        var held = counts(stock);
        int panes = Math.max(0, cost.getOrDefault("glass_pane", 0) - held.getOrDefault("glass_pane", 0));
        if (held.getOrDefault("glass", 0) < cost.getOrDefault("glass", 0) + 6 * Math.ceilDiv(panes, 16)) return false;
        for (var line : cost.entrySet()) {
            String item = line.getKey();
            if (!tile(item) && StudioMasonry.material(item) && held.getOrDefault(item, 0) < line.getValue()) return false;
        }
        for (String prefix : CUTS) {
            String rock = prefix.equals("stone_brick") ? "stone_bricks" : prefix;
            if (held.getOrDefault(rock, 0) < cost.getOrDefault(rock, 0) + debit(cost, held, rock)) return false;
        }
        return true;
    }
}
