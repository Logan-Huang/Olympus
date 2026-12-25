package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure acquisition planner. Recipes are snapshots of the server's own vanilla recipe data.
 * Sources are raw items a crew skill can actually gather. Everything else must already exist or be supplied.
 */
final class SchematicMaterials {
    private SchematicMaterials() {}

    enum Kind { CRAFT, SMELT, STONECUT }

    /** Shaped recipes list width × height slots, row-major, with an empty list for a blank cell.
     * Shapeless and single-input recipes list one entry per ingredient. Options are item paths. */
    record Recipe(String id, Kind kind, String output, int count, int width, int height, List<List<String>> slots) {
        Recipe {
            slots = slots.stream().map(List::copyOf).toList();
            if (count < 1 || count > 64) throw new IllegalArgumentException("Invalid recipe yield");
        }
        boolean shaped() { return width > 0; }
        boolean table() { return kind == Kind.CRAFT && (width > 2 || height > 2 || !shaped() && slots.size() > 4); }
    }

    record Step(Recipe recipe, int batches, List<String> inputs) {}

    record Allocation(List<String> inputs, List<String> missing, int affordable) {}

    /** Use the same whole-run count for capacity checks, crew reservations and the menu itself. */
    static int batches(Recipe recipe, Allocation run, int due) {
        return Math.min(16, Math.min(run.affordable(), Math.ceilDiv(Math.max(0, due), recipe.count())));
    }

    /** Enough lumber in one pack for a first cut, including sticks and a portable bench if needed. */
    static boolean canCut(CustomSupply.Cut cut, Map<String, Integer> held) {
        String wood = StudioTimber.species(cut.input());
        int boards = held.getOrDefault(cut.input(), 0) + (wood.equals("bamboo") ? 2 : 4)
                * held.getOrDefault(StudioTimber.log(wood), 0);
        int sticks = Math.max(0, cut.sticks() - held.getOrDefault("stick", 0));
        int bench = held.getOrDefault("crafting_table", 0) > 0 ? 0 : 4;
        return boards >= cut.boards() + 2 * Math.ceilDiv(sticks, 4) + bench;
    }

    /** The largest whole stack that one four-cell drag can polish within the worker's share. */
    static int dragSlot(Recipe recipe, List<String> inputs, int remaining, List<CraftPlan.Stack> expected) {
        if (remaining < 2 || recipe.kind() != Kind.CRAFT || recipe.table() || recipe.count() != 4
                || inputs.size() != 4 || inputs.getFirst().isEmpty()
                || inputs.stream().anyMatch(id -> !id.equals(inputs.getFirst()))) return -1;
        int best = -1;
        for (int i = 0; i < expected.size(); i++) {
            var stack = expected.get(i);
            if (stack.id().equals(inputs.getFirst()) && stack.count() > 4 && stack.count() % 4 == 0
                    && stack.count() / 4 <= remaining && (best < 0 || stack.count() > expected.get(best).count())) best = i;
        }
        return best;
    }

    /** One payable run. Four occupied slots require four units, even if all four accept the same item. */
    static Allocation allocate(Recipe recipe, Map<String, Integer> held) {
        var used = new HashMap<String, Integer>();
        var inputs = new ArrayList<String>();
        int affordable = Integer.MAX_VALUE;
        for (var slot : recipe.slots()) {
            if (slot.isEmpty()) { inputs.add(""); continue; }
            String input = null;
            for (String choice : slot) if (held.getOrDefault(choice, 0) > used.getOrDefault(choice, 0)) {
                input = choice;
                break;
            }
            if (input == null) return new Allocation(List.of(), slot, 0);
            inputs.add(input);
            int perRun = used.merge(input, 1, Integer::sum);
            affordable = Math.min(affordable, held.get(input) / perRun);
        }
        return new Allocation(inputs, List.of(), used.isEmpty() ? 0 : affordable);
    }

    record Plan(Map<String, Integer> fromStock, Map<String, Integer> gather, List<Step> steps,
                Map<String, Integer> missing, Set<String> acquirable, long effortTicks) {}

    /** Rough worker-tick costs for estimates only. A real site can be much slower. */
    static final Map<String, Integer> GATHER_TICKS = Map.of("log", 140, "cobblestone", 70, "sand", 40, "dirt", 40,
            "quartz", 140);
    static final int CRAFT_TICKS = 10, SMELT_TICKS = 200, PLACE_TICKS = 30;

    /** Split outcrop work without sending a whole crew after a handful of blocks. */
    static int fieldShare(int left, int crew, int reserved) {
        int batch = Math.clamp(Math.ceilDiv(left, crew), 8, 64);
        return Math.min(batch, Math.max(0, left - reserved));
    }

    static int passAlong(String id, int held, int left) {
        if (left < 2 || held < 4 || !(id.endsWith("_log") || id.endsWith("_planks")
                || id.equals("glass") || id.equals("stone_bricks"))) return 0;
        return Math.min(4, Math.min(left,held)/2);
    }

    static boolean kiln(String item) {
        return item.equals("glass") || item.equals("stone_bricks") || item.equals("stone");
    }

    // One worker can feed eight items into one kiln per run. A fuel charge or
    // an unlit furnace elsewhere in the yard is not a reservation for a stack.
    static int kilnShare(int left, int reserved) {
        return Math.clamp(left - reserved, 0, 8);
    }

    /** Send a real fuel item only for an unfunded load. Keep the donor's last charge. */
    static String shareFuel(int glass, Map<String,Integer> donor, Map<String,Integer> receiver) {
        if (glass <= 0 || receiver.getOrDefault("coal",0)+receiver.getOrDefault("charcoal",0) > 0
                || receiver.getOrDefault("sand",0)+receiver.getOrDefault("red_sand",0) < Math.min(4,glass)) return null;
        if (donor.getOrDefault("coal",0) >= 2) return "coal";
        return donor.getOrDefault("charcoal",0) >= 2 ? "charcoal" : null;
    }

    static int heatable(String item, int due, Map<String,Integer> held) {
        return heatable(item, due, held, 0);
    }

    static int heatable(String item, int due, Map<String,Integer> held, int sparePlanks) {
        if (!kiln(item) || due <= 0) return 0;
        int input = item.equals("glass") ? held.getOrDefault("sand",0) + held.getOrDefault("red_sand",0)
                : held.getOrDefault("cobblestone",0);
        int batch = Math.min(8, due);
        if (item.equals("stone_bricks")) batch = Math.ceilDiv(batch,4) * 4 - held.getOrDefault("stone",0);
        if (batch <= 0 || input <= 0) return 0;
        int fuel = held.getOrDefault("coal",0) + held.getOrDefault("charcoal",0);
        if (fuel == 0) {
            if (!item.equals("glass") || sparePlanks <= 0) return 0;
            batch = Math.min(batch, sparePlanks * 3 / 2);
        }
        if (item.equals("stone_bricks") && input < batch) {
            batch = (input + held.getOrDefault("stone",0)) / 4 * 4 - held.getOrDefault("stone",0);
        }
        return Math.max(0, Math.min(input,batch));
    }

    static int timberTrips(int crew, int logsNeeded) {
        if (crew < 6) return 1; // Keep small crews scouting distinct materials.
        return Math.clamp(Math.ceilDiv(logsNeeded, 8), 1, Math.max(1, crew / 2));
    }

    /** Divide whole recipe runs across the crew. A partially filled last run still costs all its inputs. */
    static int share(int left, int crew, int reserved, int batchSize) {
        int runs = Math.ceilDiv(Math.max(0, left - reserved), batchSize);
        int fair = Math.ceilDiv(Math.ceilDiv(left, batchSize), crew);
        // CustomSupply accepts up to 32 items and cuts at most eight batches at a time.
        int capacity = Math.clamp(32 / batchSize, 1, 8);
        return Math.min(Math.min(fair, runs), capacity) * batchSize;
    }

    static int gatherTicks(String item) {
        // A small load through an existing gate. Building a portal is a separate, site-dependent cost.
        if (item.equals("quartz") || item.equals("blackstone") || item.equals("crimson_fungus")
                || item.equals("crimson_stem")) return GATHER_TICKS.get("quartz");
        if (item.equals("iron_ingot") || item.equals("copper_ingot")) return SMELT_TICKS + GATHER_TICKS.get("cobblestone");
        if (item.endsWith("_log") || item.endsWith("_stem")) return GATHER_TICKS.get("log");
        if (item.contains("cobble")) return GATHER_TICKS.get("cobblestone");
        if (item.contains("sand")) return GATHER_TICKS.get("sand");
        return GATHER_TICKS.get("dirt");
    }

    private static final class Planner {
        final Map<String, List<Recipe>> byOutput = new HashMap<>();
        final Set<String> sources;
        final Set<Kind> executable;
        final Map<String, Double> cost = new HashMap<>();
        final Set<String> visiting = new HashSet<>();
        final Map<String, Integer> stock;
        final Map<String, Integer> fromStock = new TreeMap<>();
        final Map<String, Integer> gather = new TreeMap<>();
        final Map<String, Integer> missing = new TreeMap<>();
        final List<Step> steps = new ArrayList<>();
        long effort;

        Planner(List<Recipe> recipes, Set<String> sources, Set<Kind> executable, Map<String, Integer> stock) {
            for (var r : recipes) byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
            this.sources = sources;
            this.executable = executable;
            this.stock = new HashMap<>(stock);
        }

        /** Estimated raw ticks per unit, or infinity when no crew path exists. Cycles count as unavailable. */
        double cost(String item) {
            var known = cost.get(item);
            if (known != null) return known;
            if (sources.contains(item)) {
                cost.put(item, (double) gatherTicks(item));
                return gatherTicks(item);
            }
            if (!visiting.add(item) || visiting.size() > 8) {
                if (visiting.size() > 8) visiting.remove(item);
                return Double.POSITIVE_INFINITY;
            }
            double best = Double.POSITIVE_INFINITY;
            for (var r : byOutput.getOrDefault(item, List.of())) {
                if (!executable.contains(r.kind())) continue;
                double total = r.kind() == Kind.SMELT ? SMELT_TICKS : CRAFT_TICKS;
                for (var slot : r.slots()) {
                    if (slot.isEmpty()) continue;
                    double option = Double.POSITIVE_INFINITY;
                    for (String o : slot) option = Math.min(option, stock.getOrDefault(o, 0) > 0 ? 1 : cost(o));
                    total += option;
                    if (Double.isInfinite(total)) break;
                }
                best = Math.min(best, total / r.count());
            }
            visiting.remove(item);
            // Only cache results that do not depend on an item still being expanded higher in the stack.
            if (visiting.isEmpty() || Double.isFinite(best)) cost.put(item, best);
            return best;
        }

        Recipe best(String item) {
            Recipe choice = null;
            double lowest = Double.POSITIVE_INFINITY;
            for (var r : byOutput.getOrDefault(item, List.of())) {
                if (!executable.contains(r.kind())) continue;
                double total = 0;
                for (var slot : r.slots()) {
                    if (slot.isEmpty()) continue;
                    double option = Double.POSITIVE_INFINITY;
                    for (String o : slot) option = Math.min(option, stock.getOrDefault(o, 0) > 0 ? 0.5 : cost(o));
                    total += option;
                }
                total /= r.count();
                if (total < lowest) { lowest = total; choice = r; }
            }
            return choice;
        }

        String option(List<String> slot, int amount) {
            for (String o : slot) if (stock.getOrDefault(o, 0) >= amount) return o;
            String cheapest = null;
            double lowest = Double.POSITIVE_INFINITY;
            for (String o : slot) {
                double c = cost(o);
                if (c < lowest) { lowest = c; cheapest = o; }
            }
            return cheapest;
        }

        void need(String item, int amount, int depth) {
            if (amount <= 0) return;
            int held = stock.getOrDefault(item, 0);
            int used = Math.min(held, amount);
            if (used > 0) {
                stock.put(item, held - used);
                if (depth == 0) fromStock.merge(item, used, Integer::sum);
                amount -= used;
            }
            if (amount == 0) return;
            if (sources.contains(item)) {
                gather.merge(item, amount, Integer::sum);
                effort += (long) amount * gatherTicks(item);
                return;
            }
            var recipe = depth < 8 && Double.isFinite(cost(item)) ? best(item) : null;
            if (recipe == null) {
                missing.merge(item, amount, Integer::sum);
                return;
            }
            int batches = Math.ceilDiv(amount, recipe.count());
            var inputs = new ArrayList<String>();
            for (var slot : recipe.slots()) {
                if (slot.isEmpty()) { inputs.add(""); continue; }
                String choice = option(slot, batches);
                inputs.add(choice);
                need(choice, batches, depth + 1);
            }
            steps.add(new Step(recipe, batches, inputs));
            effort += (long) batches * (recipe.kind() == Kind.SMELT ? SMELT_TICKS : CRAFT_TICKS);
            int extra = batches * recipe.count() - amount;
            if (extra > 0) stock.merge(item, extra, Integer::sum);
        }
    }

    static Plan plan(Map<String, Integer> bill, Map<String, Integer> stock, List<Recipe> recipes,
                     Set<String> sources, Set<Kind> executable) {
        var planner = new Planner(recipes, sources, executable, stock);
        var acquirable = new HashSet<String>();
        // Price everything before reserving stock so the choice of recipe does not depend on bill order.
        for (String item : bill.keySet()) if (stock.getOrDefault(item, 0) > 0 || Double.isFinite(planner.cost(item)))
            acquirable.add(item);
        var ordered = new LinkedHashMap<String, Integer>();
        bill.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> ordered.put(e.getKey(), e.getValue()));
        for (var e : ordered.entrySet()) planner.need(e.getKey(), e.getValue(), 0);
        long effort = planner.effort;
        for (int count : bill.values()) effort += (long) count * PLACE_TICKS;
        return new Plan(Map.copyOf(planner.fromStock), Map.copyOf(planner.gather), List.copyOf(planner.steps),
                Map.copyOf(planner.missing), Set.copyOf(acquirable), effort);
    }

    /** True when the crew could obtain the item from nothing with the given skills and recipes. */
    static boolean sourceable(String item, List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return sourcing(recipes, sources, executable).test(item);
    }

    /** One shared, memoized price table for many questions about the same recipe book. */
    static java.util.function.Predicate<String> sourcing(List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        var planner = new Planner(recipes, sources, executable, Map.of());
        return item -> Double.isFinite(planner.cost(item));
    }

    /** The cheapest executable recipe for an item given what is already held, or null. */
    static Recipe recipe(String item, Map<String, Integer> held, List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return new Planner(recipes, sources, executable, held).best(item);
    }

    private static final List<String> CUTS = List.of("_log", "_wood", "_planks", "_stairs", "_slab", "_fence", "_fence_gate",
            "_door", "_trapdoor", "_sign", "_button", "_pressure_plate");

    /** What a search looks for: every cut of one wood comes from the same trees. Other items stand for themselves. */
    static String raw(String item, java.util.Set<String> sources) {
        for (var cut : CUTS) if (item.endsWith(cut)) {
            String log = item.substring(0, item.length() - cut.length()) + "_log";
            if (sources.contains(log)) return log;
        }
        return item;
    }
}
