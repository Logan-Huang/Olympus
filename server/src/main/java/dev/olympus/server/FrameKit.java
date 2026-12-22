package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A worker's exact imported bill. Reserve finished parts first, then cut only surplus ingredients. */
record FrameKit(List<Batch> batches, String shortage) {
    record Batch(String recipe, String output, int times, Map<String, Integer> reserved, String planks) {
        Batch(String recipe, String output, int times, Map<String, Integer> reserved) {
            this(recipe, output, times, reserved, null);
        }
        /** Keep slot numbers intact. Ordinary menu checks still use the complete, real inventory. */
        List<Stack> inputs(List<Stack> stock) {
            var keep = new TreeMap<>(reserved);
            var usable = new ArrayList<Stack>();
            for (var stack : stock) {
                int held = Math.min(stack.count(), keep.getOrDefault(stack.id(), 0));
                keep.merge(stack.id(), -held, Integer::sum);
                boolean match = switch (recipe) {
                    case "planks" -> output.equals(CraftPlan.logFamily(stack.id()) + "_planks");
                    case "stone_bricks" -> stack.id().equals("stone");
                    case "glass_pane" -> stack.id().equals("glass");
                    case "shield" -> stack.id().equals("iron_ingot") || stack.id().equals(planks);
                    default -> stack.id().equals("stick") || stack.id().equals(planks == null ? boards(output) : planks);
                };
                usable.add(!match || stack.count() == held ? Stack.EMPTY : new Stack(stack.id(), stack.count() - held));
            }
            return usable;
        }
    }

    private static String boards(String item) { return item.substring(0, item.lastIndexOf('_')) + "_planks"; }

    static FrameKit prepare(Map<String, Integer> cost, List<Stack> inventory) {
        var stock = new TreeMap<String, Integer>();
        for (var s : inventory) stock.merge(s.id(), s.count(), Integer::sum);
        var required = new TreeMap<String, Integer>();
        var finish = new ArrayList<Batch>();
        for (var line : new TreeMap<>(cost).entrySet()) {
            var item = line.getKey();
            int lack = line.getValue() - stock.getOrDefault(item, 0);
            if (lack <= 0 || HouseEnvelope.family(item, "_planks")) continue;
            if (item.equals("glass_pane") || item.equals("stone_bricks")) {
                boolean glass = item.equals("glass_pane");
                int times = Math.ceilDiv(lack, glass ? 16 : 4);
                required.merge(glass ? "glass" : "stone", times * (glass ? 6 : 4), Integer::sum);
                finish.add(new Batch(item, item, times, cost));
                continue;
            }
            if (!HouseEnvelope.family(item, "_fence") && !HouseEnvelope.family(item, "_stairs")
                    && !HouseEnvelope.family(item, "_slab") && !HouseEnvelope.family(item, "_door"))
                return missing(item, lack);
            String recipe = item.substring(item.lastIndexOf('_') + 1);
            int perBatch = switch (recipe) { case "stairs" -> 4; case "slab" -> 6; default -> 3; };
            int count = Math.ceilDiv(lack, perBatch);
            int planks = switch (recipe) { case "fence" -> 4; case "slab" -> 3; default -> 6; };
            required.merge(boards(item), planks * count, Integer::sum);
            if (recipe.equals("fence")) required.merge("stick", 2 * count, Integer::sum);
            finish.add(new Batch(recipe, item, count, cost));
        }
        for (var item : cost.keySet()) {
            if (HouseEnvelope.family(item, "_planks")) required.putIfAbsent(item, 0);
        }
        var cuts = new ArrayList<Batch>();
        for (var line : required.entrySet()) {
            var item = line.getKey();
            int lack = line.getValue() + cost.getOrDefault(item, 0) - stock.getOrDefault(item, 0);
            if (lack <= 0) continue;
            if (!HouseEnvelope.family(item, "_planks")) return missing(item, lack);
            int logs = Math.ceilDiv(lack, item.equals("bamboo_planks") ? 2 : 4);
            var cut = new Batch("planks", item, logs, cost);
            if (CraftPlan.prepare("planks", logs, 2, cut.inputs(inventory)).isEmpty()) return missing(item, lack);
            cuts.add(cut);
        }
        cuts.addAll(finish);
        return new FrameKit(List.copyOf(cuts), null);
    }

    private static FrameKit missing(String material, int quantity) {
        return new FrameKit(List.of(), "exact plan needs " + quantity + " more " + material);
    }
}
