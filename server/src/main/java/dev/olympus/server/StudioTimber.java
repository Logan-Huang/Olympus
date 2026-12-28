package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.FrameKit.Batch;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A named palette is an inventory contract. No spare oak pays a spruce debt. */
record StudioTimber(String wood, String missing, Map<String, Integer> needs, List<Batch> milling, List<Batch> cuts) {
    static String log(String wood) {
        return wood + switch (wood) {
            case "bamboo" -> "_block";
            case "crimson", "warped" -> "_stem";
            default -> "_log";
        };
    }

    static String species(String id) { return id.substring(0, id.lastIndexOf('_')); }

    /** The log that boards, stairs, slabs and all else out of boards begin with, or null for what is made of something else. */
    static String source(String item) {
        String boards = CustomSupply.Cut.price(item, 1) instanceof CustomSupply.Cut cut ? cut.input() : item;
        return HouseEnvelope.family(boards, "_planks") ? log(species(boards)) : null;
    }

    static boolean accepts(String id, String family) {
        return family == null || id.equals(log(family)) || id.equals(family + "_planks");
    }

    /** The exact raw quote, excluding finished cuts and boards that can also settle that debt. */
    String shortage() {
        return needs.entrySet().stream()
                .filter(e -> HouseEnvelope.log(e.getKey()))
                .sorted(Map.Entry.comparingByKey()).map(e -> describe(species(e.getKey()), e.getValue()))
                .collect(java.util.stream.Collectors.joining(" and "));
    }

    static String describe(String wood, int amount) {
        return amount + " " + (wood == null ? "log" : log(wood).replace('_', ' ')) + (amount == 1 ? "" : "s");
    }

    static HouseTimber reserve(Map<String,Integer> cost, List<Stack> inventory, boolean leader, String wood) {
        var held = GalleryRoof.counts(inventory);
        var boards = new TreeMap<String,Integer>();
        var posts = new TreeMap<String,Integer>();
        var cuts = new ArrayList<Batch>();
        var milling = new ArrayList<Batch>();
        var needs = new TreeMap<String,Integer>();
        int fences = 0, stairs = 0, slabs = 0;
        for (var line : new TreeMap<>(cost).entrySet()) {
            String id = line.getKey();
            int n = Math.max(0, line.getValue());
            if (n == 0) continue;
            if (HouseEnvelope.log(id)) {
                posts.merge(CraftPlan.logFamily(id), n, Integer::sum);
                continue;
            }
            if (HouseEnvelope.family(id, "_planks")) {
                boards.merge(species(id), n, Integer::sum);
                continue;
            }
            int due = n - held.getOrDefault(id, 0);
            if (due <= 0) continue;
            if (id.equals("glass_pane")) {
                cuts.add(new Batch(id, id, Math.ceilDiv(due, 16), Map.of()));
                continue;
            }
            int count, input;
            if (HouseEnvelope.family(id, "_fence")) {
                count = Math.ceilDiv(due, 3);
                input = 4;
                fences += count;
            } else if (HouseEnvelope.family(id, "_stairs")) {
                count = Math.ceilDiv(due, 4);
                input = 6;
                stairs += count;
            } else if (HouseEnvelope.family(id, "_slab")) {
                count = Math.ceilDiv(due, 6);
                input = 3;
                slabs += count;
            } else continue;
            boards.merge(species(id), count * input, Integer::sum);
            needs.put(id, due);
            cuts.add(new Batch(id.substring(id.lastIndexOf('_') + 1), id, count, Map.of()));
        }
        int ladders = Math.ceilDiv(Math.max(0, cost.getOrDefault("ladder", 0) - held.getOrDefault("ladder", 0)), 3);
        int sticks = Math.ceilDiv(Math.max(0, 2 * fences + 7 * ladders - held.getOrDefault("stick", 0)), 4);
        boolean door = leader && held.getOrDefault(wood + "_door", 0) == 0;
        boolean table = leader && held.getOrDefault("crafting_table", 0) == 0;
        boards.merge(wood, 2 * sticks + (door ? 6 : 0) + (table ? 4 : 0), Integer::sum);
        posts.keySet().forEach(family -> boards.putIfAbsent(family, 0));
        int raw = 0, batches = 0;
        String missing = null;
        for (var line : boards.entrySet()) {
            String family = line.getKey();
            String plank = family + "_planks", trunk = log(family);
            int need = Math.max(0, line.getValue() - held.getOrDefault(plank, 0));
            int yield = family.equals("bamboo") ? 2 : 4;
            int mill = Math.ceilDiv(need, yield);
            int postsDue = posts.getOrDefault(family, 0);
            int logs = held.getOrDefault(trunk, 0);
            int shortfall = postsDue + mill - logs;
            if (shortfall > 0) {
                raw += shortfall;
                needs.put(trunk, shortfall);
                int panels = need - Math.max(0, logs - postsDue) * yield;
                if (panels > 0) needs.put(plank, panels);
                if (missing == null || family.equals(wood)) missing = family;
            }
            batches += mill;
            while (mill > 0) {
                int count = Math.min(mill, 64);
                milling.add(new Batch("planks", plank, count, Map.of(trunk, postsDue)));
                mill -= count;
            }
        }
        return new HouseTimber(raw, batches, sticks, fences, stairs, slabs, ladders, table, door,
                new StudioTimber(wood, missing, Map.copyOf(needs), List.copyOf(milling), List.copyOf(cuts)));
    }

    Batch assembly(String recipe, int times) {
        String item = recipe.equals("door") ? wood + "_door" : recipe.equals("sticks") ? "stick" : recipe;
        return new Batch(recipe, item, times, Map.of(), wood + "_planks");
    }
}
