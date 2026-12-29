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

    /** WORLD is done with a tool or water in the open and not in a menu: stripping, hardening, carving. */
    enum Kind { CRAFT, SMELT, STONECUT, WORLD }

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

    record Step(Recipe recipe, int batches, List<String> inputs) {
        Step { inputs = List.copyOf(inputs); }
    }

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
        return allocate(recipe, held, null);
    }

    /** Recheck a quoted craft against this pack. Substituting another wood can spend its parent's boards. */
    static Allocation allocate(Step step, Map<String, Integer> held) {
        return allocate(step.recipe(), held, step);
    }

    private static Allocation allocate(Recipe recipe, Map<String, Integer> held, Step step) {
        var used = new HashMap<String, Integer>();
        var inputs = new ArrayList<String>();
        int affordable = step == null ? Integer.MAX_VALUE : step.batches();
        for (var slot : recipe.slots()) {
            if (slot.isEmpty()) { inputs.add(""); continue; }
            if (step != null) {
                String planned = step.inputs().get(inputs.size());
                if (!slot.contains(planned)) throw new IllegalArgumentException("Invalid planned ingredient");
                slot = List.of(planned);
            }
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

    /** @param shut raw materials that a crew skill could gather, but not before the crew gets the tool or access for them */
    record Plan(Map<String, Integer> fromStock, Map<String, Integer> gather, List<Step> steps,
                Map<String, Integer> missing, Set<String> acquirable, long effortTicks, Map<String, Integer> shut, Map<String, Integer> left) {}

    /** Rough worker-tick costs for estimates only. A real site can be much slower. */
    static final Map<String, Integer> GATHER_TICKS = Map.of("log", 140, "cobblestone", 70, "sand", 40, "dirt", 40);
    static final int CRAFT_TICKS = 10, SMELT_TICKS = 200, PLACE_TICKS = 30, WORLD_TICKS = 40;
    static int runTicks(Kind kind) { return kind == Kind.SMELT ? SMELT_TICKS : kind == Kind.WORLD ? WORLD_TICKS : CRAFT_TICKS; }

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

    /** The last charge of glass may be paid by two stacks. Only one colour fits in a furnace.
     * Return zero to keep the usual dispatch minimum if the pack cannot finish the order. */
    static int glassLoad(int due, List<String> inputs, Map<String, Integer> pack) {
        if (due <= 0 || due > SmeltPlan.LEAST) return 0;
        int sand = inputs.contains("sand") ? pack.getOrDefault("sand", 0) : 0;
        int red = inputs.contains("red_sand") ? pack.getOrDefault("red_sand", 0) : 0;
        return sand + red >= due ? Math.min(due, Math.max(sand, red)) : 0;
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
        // The way there and back through an existing gate, spread over a whole load. Building a portal is a separate cost.
        if (HaulPlan.known(item)) return 60 + HaulPlan.pace(item);
        // Laid out beside the site. The hours it takes are nobody's work, but no house waits for much of it.
        if (CopperGrid.stage(item) > 0) return (item.endsWith("_copper") ? 1600 : 400) + 800 * CopperGrid.stage(item);
        if (item.equals("iron_ingot") || item.equals("copper_ingot")) return SMELT_TICKS + GATHER_TICKS.get("cobblestone");
        if (item.endsWith("_log") || item.endsWith("_stem")) return GATHER_TICKS.get("log");
        if (item.contains("cobble")) return GATHER_TICKS.get("cobblestone");
        if (item.contains("sand")) return GATHER_TICKS.get("sand");
        return DEAR.getOrDefault(item, GATHER_TICKS.get("dirt"));
    }

    /** Raw materials that take a search, a deep mine or a long way. Ticks for one piece, with its share of the trip. */
    private static final Map<String, Integer> DEAR = Map.ofEntries(Map.entry("coal", 120), Map.entry("gold_ingot", 520),
            Map.entry("lapis_lazuli", 200), Map.entry("redstone", 180), Map.entry("diamond", 1600), Map.entry("emerald", 2400),
            Map.entry("obsidian", 2400), Map.entry("amethyst_shard", 240), Map.entry("glowstone_dust", 120),
            Map.entry("nether_brick", 140), Map.entry("nether_bricks", 160), Map.entry("netherrack", 60),
            Map.entry("end_stone", 260), Map.entry("chorus_fruit", 320), Map.entry("purpur_block", 420),
            Map.entry("prismarine_shard", 420), Map.entry("prismarine_crystals", 480), Map.entry("honeycomb", 1500),
            Map.entry("ink_sac", 400), Map.entry("string", 400), Map.entry("bone", 400), Map.entry("raw_iron", 90),
            Map.entry("raw_copper", 80), Map.entry("raw_gold", 320), Map.entry("gravel", 45), Map.entry("clay_ball", 45),
            Map.entry("wheat", 160));

    /** A price from here on needs a source that is shut for now. A shut source costs so much that no recipe hides it. */
    static final double SHUT = 1e7;
    private static final double LOCKED = 1e13;
    /** More than any recipe takes, and far below {@link #SHUT}. */
    private static final double UNSEEN = 1e5;

    /** The recipe book as the crew can use it today: every recipe by its output, and the cheapest price of one piece of
     * everything from raw sources alone. Immutable and priced once, because the same book answers thousands of questions. */
    static final class Routes {
        private final List<Recipe> recipes;
        private final Set<String> sources, shut, unseen;
        private final Set<Kind> executable;
        private final Map<String, List<Recipe>> byOutput = new HashMap<>();
        private final Map<String, Double> price = new HashMap<>();

        private Routes(List<Recipe> recipes, Set<String> sources, Set<String> shut, Set<String> unseen, Set<Kind> executable) {
            this.recipes = recipes;
            this.sources = sources;
            this.shut = shut;
            this.unseen = unseen;
            this.executable = executable;
            for (var r : recipes) if (executable.contains(r.kind())) byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
            settle();
        }

        /**
         * A price only ever falls, and a fall is passed on to the recipes that use the item. Slots with the same options
         * share one running minimum, so a tag with forty kinds of wood is looked through once and not in every recipe.
         */
        private void settle() {
            var groups = new HashMap<List<String>, Integer>();
            var members = new HashMap<String, List<Integer>>();
            var users = new ArrayList<List<Recipe>>();
            var slots = new java.util.IdentityHashMap<Recipe, int[]>();
            for (var ways : byOutput.values()) for (var r : ways) {
                var used = r.slots().stream().filter(slot -> !slot.isEmpty()).mapToInt(slot -> groups.computeIfAbsent(slot, options -> {
                    users.add(new ArrayList<>());
                    for (var option : Set.copyOf(options)) members.computeIfAbsent(option, k -> new ArrayList<>()).add(users.size() - 1);
                    return users.size() - 1;
                })).toArray();
                slots.put(r, used);
                java.util.Arrays.stream(used).distinct().forEach(group -> users.get(group).add(r));
            }
            double[] least = new double[users.size()];
            java.util.Arrays.fill(least, Double.POSITIVE_INFINITY);
            var fallen = new java.util.ArrayDeque<String>();
            for (var raw : sources) {
                price.put(raw, gatherTicks(raw) + (shut.contains(raw) ? LOCKED : unseen.contains(raw) ? UNSEEN : 0));
                fallen.add(raw);
            }
            // Vanilla settles after a few thousand steps. The bound only guards against a broken recipe book.
            for (int step = 0; !fallen.isEmpty() && step < 1_000_000; step++) {
                String item = fallen.removeFirst();
                double now = price.get(item);
                for (int group : members.getOrDefault(item, List.of())) {
                    if (now >= least[group] - 1e-6) continue;
                    least[group] = now;
                    for (var r : users.get(group)) {
                        if (source(r.output())) continue;
                        double total = runTicks(r.kind());
                        for (int slot : slots.get(r)) total += least[slot];
                        total /= r.count();
                        if (total >= price(r.output()) - 1e-6) continue;
                        price.put(r.output(), total);
                        fallen.add(r.output());
                    }
                }
            }
        }

        boolean source(String item) { return sources.contains(item) && !shut.contains(item); }
        boolean shut(String item) { return sources.contains(item) && shut.contains(item); }
        double price(String item) { return price.getOrDefault(item, Double.POSITIVE_INFINITY); }
        /** The crew can get this today from nothing. */
        boolean open(String item) { return price(item) < SHUT; }
        /** The crew has skills for the whole way, though some access may still be missing. */
        boolean known(String item) { return price.containsKey(item); }
        List<Recipe> ways(String item) { return byOutput.getOrDefault(item, List.of()); }

        private boolean same(List<Recipe> recipes, Set<String> sources, Set<String> shut, Set<String> unseen, Set<Kind> executable) {
            return this.sources.equals(sources) && this.shut.equals(shut) && this.unseen.equals(unseen) && this.executable.equals(executable)
                    && (this.recipes == recipes || this.recipes.equals(recipes));
        }

        /** Price a few items with what is in stock almost for free, until nothing changes. Vanilla chains are at most a dozen long. */
        private void relax(java.util.Collection<String> items, Map<String, Double> known, Map<String, Integer> stock) {
            boolean changed = true;
            for (int pass = 0; changed && pass < 24; pass++) {
                changed = false;
                for (var item : items) {
                    if (source(item)) continue;
                    double best = known.getOrDefault(item, Double.POSITIVE_INFINITY), before = best;
                    for (var r : ways(item)) {
                        double total = runTicks(r.kind());
                        for (var slot : r.slots()) {
                            if (slot.isEmpty()) continue;
                            double option = Double.POSITIVE_INFINITY;
                            for (String o : slot) option = Math.min(option, stock.getOrDefault(o, 0) > 0 ? 1
                                    : Math.min(price(o), known.getOrDefault(o, Double.POSITIVE_INFINITY)));
                            total += option;
                            if (total == Double.POSITIVE_INFINITY) break;
                        }
                        best = Math.min(best, total / r.count());
                    }
                    if (best < before - 1e-6) {
                        known.put(item, best);
                        changed = true;
                    }
                }
            }
        }
    }

    private static final java.util.concurrent.CopyOnWriteArrayList<Routes> PRICED = new java.util.concurrent.CopyOnWriteArrayList<>();

    static Routes routes(List<Recipe> recipes, Set<String> sources, Set<String> shut, Set<Kind> executable) {
        return routes(recipes, sources, shut, Set.of(), executable);
    }

    /** @param unseen open sources that somebody has to look for first. Anything that also comes from another one is made of that */
    static Routes routes(List<Recipe> recipes, Set<String> sources, Set<String> shut, Set<String> unseen, Set<Kind> executable) {
        for (var known : PRICED) if (known.same(recipes, sources, shut, unseen, executable)) return known;
        var fresh = new Routes(List.copyOf(recipes), Set.copyOf(sources), Set.copyOf(shut), Set.copyOf(unseen), Set.copyOf(executable));
        PRICED.add(fresh);
        while (PRICED.size() > 16) PRICED.removeFirst();
        return fresh;
    }

    static Routes routes(List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return routes(recipes, sources, Set.of(), executable);
    }

    private static final class Planner {
        final Routes routes;
        final Map<String, Integer> stock;
        /** Prices of things that only the stock opens a way to. */
        final Map<String, Double> opened = new HashMap<>();
        final Set<String> examined = new HashSet<>();
        final Set<String> visiting = new HashSet<>();
        final Map<String, Integer> fromStock = new TreeMap<>();
        final Map<String, Integer> gather = new TreeMap<>();
        final Map<String, Integer> missing = new TreeMap<>();
        final Map<String, Integer> shut = new TreeMap<>();
        final List<Step> steps = new ArrayList<>();
        long effort;

        /** The kind of wood that the crew cuts here, as "spruce_". Decides where any other costs the same. */
        final String wood;

        Planner(Routes routes, Map<String, Integer> stock, String wood) {
            this.routes = routes;
            this.stock = new HashMap<>(stock);
            this.wood = wood;
        }

        /** Estimated raw ticks per unit, or infinity when no crew path exists. */
        double cost(String item) {
            double plain = routes.price(item);
            if (plain < SHUT || stock.isEmpty()) return plain;
            if (examined.add(item)) examine(item);
            return Math.min(plain, opened.getOrDefault(item, Double.POSITIVE_INFINITY));
        }

        /** No open source leads to this item. Price what the stock can still be turned into on the way to it. */
        private void examine(String item) {
            var closure = new java.util.LinkedHashSet<String>();
            var todo = new java.util.ArrayDeque<String>(List.of(item));
            while (!todo.isEmpty() && closure.size() < 4096) {
                String next = todo.removeFirst();
                if (routes.open(next) || !closure.add(next)) continue;
                for (var r : routes.ways(next)) for (var slot : r.slots()) for (var o : slot)
                    if (!closure.contains(o) && !routes.open(o)) todo.add(o);
            }
            examined.addAll(closure);
            routes.relax(closure, opened, stock);
        }

        /** The cheapest recipe, with ingredients at hand almost free. {@code amount} pieces have to be paid for. */
        Recipe best(String item, int amount) {
            Recipe choice = null;
            double lowest = Double.POSITIVE_INFINITY;
            for (var r : routes.ways(item)) {
                int runs = Math.ceilDiv(amount, r.count());
                double total = 0;
                for (var slot : r.slots()) {
                    if (slot.isEmpty()) continue;
                    double option = Double.POSITIVE_INFINITY;
                    for (String o : slot) {
                        int held = stock.getOrDefault(o, 0);
                        double price = held >= runs ? 0.5 : cost(o);
                        // A few pieces of something nobody can gather still beat nothing at all.
                        option = Math.min(option, held > 0 && price >= SHUT ? 1 : price);
                    }
                    total += option;
                }
                total /= r.count();
                if (total < lowest) { lowest = total; choice = r; }
            }
            return choice;
        }

        String option(List<String> slot, int amount, Map<String, Integer> taken) {
            for (String o : slot) if (stock.getOrDefault(o, 0) - taken.getOrDefault(o, 0) >= amount) return o;
            String cheapest = slot.getFirst();
            double lowest = Double.POSITIVE_INFINITY;
            for (String o : slot) {
                double c = cost(o) - (wood != null && o.startsWith(wood) ? 1e-3 : 0);
                // Of two that cost the same, the one that can be made from what is here. So all wood is of one kind.
                if (c < lowest || c == lowest && c < SHUT && !atHand(cheapest) && atHand(o)) { lowest = c; cheapest = o; }
            }
            return cheapest;
        }

        /** Something of every input of one recipe is in stock. */
        private boolean atHand(String item) {
            return routes.ways(item).stream().anyMatch(r -> r.slots().stream()
                    .allMatch(slot -> slot.isEmpty() || slot.stream().anyMatch(o -> stock.getOrDefault(o, 0) > 0)));
        }

        /** How many of these the loose material in the packs pays for, see {@link FieldMaterials#substitute}. A trip for one mostly brings the other. */
        private int loose(String item, int amount) {
            String raw = FieldMaterials.substitute(item);
            return raw.isEmpty() || routes.ways(item).isEmpty() ? 0 : Math.min(amount, FieldMaterials.pressed(stock.getOrDefault(raw, 0)));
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
            if (routes.source(item)) {
                int loose = loose(item, amount);
                if (amount > loose) {
                    gather.merge(item, amount - loose, Integer::sum);
                    effort += (long) (amount - loose) * gatherTicks(item);
                }
                if (loose == 0) return;
                amount = loose;
            }
            double price = cost(item);
            if (routes.shut(item) && price >= SHUT) {
                shut.merge(item, amount, Integer::sum);
                return;
            }
            boolean possible = depth < 16 && price < Double.POSITIVE_INFINITY && !visiting.contains(item);
            if (possible && amount > 1 && (MossRecipes.supports(item) || item.equals("glass"))) {
                amount = useStacks(item, amount, depth);
                if (amount == 0) return;
            }
            var recipe = possible ? best(item, amount) : null;
            if (recipe == null) {
                missing.merge(item, amount, Integer::sum);
                return;
            }
            make(recipe, amount, depth);
        }

        /** Spend partial stacks on separate runs before pricing a trip for the remainder. */
        private int useStacks(String item, int amount, int depth) {
            for (var way : routes.ways(item)) {
                var plant = MossRecipes.plant(way);
                List<String> options;
                if (plant != null) options = List.of(plant);
                else if (item.equals("glass") && way.kind() == Kind.SMELT && way.count() == 1 && way.slots().size() == 1)
                    options = way.slots().getFirst();
                else continue;
                for (String input : options) {
                    int runs = Math.min(amount, stock.getOrDefault(input, 0));
                    if (runs <= 0) continue;
                    make(way, runs, depth);
                    amount -= runs;
                    if (amount == 0) return 0;
                }
            }
            return amount;
        }

        private void make(Recipe recipe, int amount, int depth) {
            String item = recipe.output();
            visiting.add(item);
            int batches = Math.ceilDiv(amount, recipe.count());
            var inputs = new ArrayList<String>();
            var taken = new LinkedHashMap<String, Integer>();
            for (var slot : recipe.slots()) {
                if (slot.isEmpty()) { inputs.add(""); continue; }
                String choice = option(slot, batches, taken);
                inputs.add(choice);
                taken.merge(choice, batches, Integer::sum);
            }
            for (var input : taken.entrySet()) need(input.getKey(), input.getValue(), depth + 1);
            visiting.remove(item);
            steps.add(new Step(recipe, batches, inputs));
            effort += (long) batches * runTicks(recipe.kind());
            int extra = batches * recipe.count() - amount;
            if (extra > 0) stock.merge(item, extra, Integer::sum);
        }
    }

    static Plan plan(Map<String, Integer> bill, Map<String, Integer> stock, List<Recipe> recipes,
                     Set<String> sources, Set<Kind> executable) {
        return plan(bill, stock, routes(recipes, sources, executable));
    }

    static Plan plan(Map<String, Integer> bill, Map<String, Integer> stock, Routes routes) { return plan(bill, stock, routes, null); }

    /** @param log the wood of the place, taken wherever any other would cost the same, or null */
    static Plan plan(Map<String, Integer> bill, Map<String, Integer> stock, Routes routes, String log) {
        var planner = new Planner(routes, stock, log == null ? null : log.substring(0, log.lastIndexOf('_') + 1));
        var acquirable = new HashSet<String>();
        // Price everything before reserving stock so the choice of recipe does not depend on bill order.
        for (String item : bill.keySet()) if (stock.getOrDefault(item, 0) > 0 || planner.cost(item) < SHUT) acquirable.add(item);
        var ordered = new TreeMap<>(bill);
        // A vine for a wall or red sand for the garden has no alternative of its own.
        for (var raw : List.of("moss_block", "vine", "sand", "red_sand"))
            if (stock.containsKey(raw) && ordered.containsKey(raw)) planner.need(raw, ordered.remove(raw), 0);
        // Keep boards due as blocks out of earlier, interchangeable crafts such as sticks.
        for (var e : ordered.entrySet()) if (e.getKey().endsWith("_planks")) {
            int reserved = Math.min(e.getValue(), stock.getOrDefault(e.getKey(), 0));
            if (reserved > 0) {
                planner.need(e.getKey(), reserved, 0);
                e.setValue(e.getValue() - reserved);
            }
        }
        for (var e : ordered.entrySet()) planner.need(e.getKey(), e.getValue(), 0);
        long effort = planner.effort;
        for (int count : bill.values()) effort += (long) count * PLACE_TICKS;
        return new Plan(Map.copyOf(planner.fromStock), Map.copyOf(planner.gather), List.copyOf(planner.steps),
                Map.copyOf(planner.missing), Set.copyOf(acquirable), effort, Map.copyOf(planner.shut), Map.copyOf(planner.stock));
    }

    /** Whether the crew can get an item today once it may also use up what it holds. */
    static java.util.function.Predicate<String> payable(Map<String, Integer> stock, Routes routes) {
        var planner = new Planner(routes, stock, null);
        return item -> stock.getOrDefault(item, 0) > 0 || planner.cost(item) < SHUT;
    }

    /** True when the crew could obtain the item from nothing with the given skills and recipes. */
    static boolean sourceable(String item, List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return sourcing(recipes, sources, executable).test(item);
    }

    /** One shared price table for many questions about the same recipe book. */
    static java.util.function.Predicate<String> sourcing(List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return routes(recipes, sources, executable)::open;
    }

    /** The cheapest executable recipe for an item given what is already held, or null. */
    static Recipe recipe(String item, Map<String, Integer> held, List<Recipe> recipes, Set<String> sources, Set<Kind> executable) {
        return new Planner(routes(recipes, sources, executable), held, null).best(item, 1);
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
