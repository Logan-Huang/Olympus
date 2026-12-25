package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans how one crew member obtains a requested item the survival way, from that member's own carried stock.
 * Pure: it reads a snapshot of plain inventory stacks and returns ordered steps for existing skills (chopping,
 * the crafting grid or a portable bench, the exposed-stone quarry, a furnace and the standing mining progression).
 * It never creates items. The caller re-plans after every real action, so a dropped log or a lost pickup simply
 * changes the next step. Recipes come from {@link CraftPlan}; furnace recipes from {@link SmeltPlan}.
 */
final class Procurement {
    private Procurement() {}

    enum Kind { CHOP, CRAFT, QUARRY, SMELT, MINE, FAIL }

    /** CRAFT and SMELT name a recipe and a number of crafts or items; the others name a product and an amount. */
    record Step(Kind kind, String item, int count, String reason) {
        Step(Kind kind, String item, int count) { this(kind, item, count, ""); }
    }

    /** What is usable without carrying it: a table or furnace in reach, and the best pickaxe tier held. */
    record Site(boolean table, boolean furnace, int pickTier) {
        static final Site NONE = new Site(false, false, 0);
    }

    /** One wanted item and the amount to hold at the end. */
    record Want(String item, int count) {}

    private static final Map<String, String> SMELTED = Map.of(
            "stone", "cobblestone", "charcoal", ItemNames.LOGS, "iron_ingot", "raw_iron",
            "gold_ingot", "raw_gold", "copper_ingot", "raw_copper", "glass", "sand");
    /** Minimum pickaxe tier (see {@link FieldTools#tier}) to mine each ore. Diamonds plan their own tools. */
    private static final Map<String, Integer> ORES = Map.of(
            "coal", 1, "raw_iron", 2, "raw_copper", 2, "lapis_lazuli", 2, "raw_gold", 4, "redstone", 4, "diamond", 0);
    private static final Set<String> STONE = Set.of("cobblestone", "cobbled_deepslate", "blackstone");
    private static final List<String> OVERWORLD = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
            "mangrove", "cherry", "pale_oak");
    private static final int MAX_STEPS = 160;

    /** True when {@code id} belongs to a requested or ingredient group. Concrete ids only match themselves. */
    static boolean member(String group, String id) {
        if (id == null || id.isEmpty() || id.contains(":")) return false;
        String family = CraftPlan.logFamily(id);
        return switch (group) {
            case ItemNames.LOGS -> family != null && OVERWORLD.contains(family);
            case ItemNames.PLANKS, "#planks" -> id.endsWith("_planks") && CraftPlan.woods().contains(id.substring(0, id.length() - 7));
            case ItemNames.FOOD -> ItemNames.EDIBLE.contains(id);
            case "#stone" -> STONE.contains(id);
            case "#coal" -> id.equals("coal") || id.equals("charcoal");
            case "#logs" -> family != null && !family.equals("bamboo");
            case "#slabs" -> id.endsWith("_slab") && CraftPlan.woods().contains(id.substring(0, id.length() - 5));
            default -> group.startsWith("log:") ? group.substring(4).equals(family) : group.equals(id);
        };
    }

    static int count(List<Stack> inventory, String group) {
        return inventory.stream().filter(s -> member(group, s.id())).mapToInt(Stack::count).sum();
    }

    /** Whether any route exists from an empty pack, for an honest reply before anyone starts. */
    static Step route(String item) {
        var steps = plan(item, 1, List.of(), Site.NONE);
        return steps.isEmpty() ? null : steps.getFirst().kind() == Kind.FAIL ? steps.getFirst() : null;
    }

    /**
     * The next action, with every chop in the plan combined so the trees are visited once, and every plank craft
     * the carried logs allow combined into one visit to the crafting grid.
     */
    static Step next(String item, int count, List<Stack> inventory, Site site) {
        return next(plan(item, count, inventory, site), inventory);
    }

    static Step next(List<Step> steps, List<Stack> inventory) {
        if (steps.isEmpty()) return null;
        var first = steps.getFirst();
        if (first.kind() == Kind.CHOP) {
            int logs = steps.stream().filter(s -> s.kind() == Kind.CHOP && s.item().equals(first.item()))
                    .mapToInt(Step::count).sum();
            return new Step(Kind.CHOP, first.item(), Math.min(64, logs));
        }
        if (first.kind() == Kind.CRAFT && first.item().equals("planks")) {
            int crafts = steps.stream().filter(s -> s.kind() == Kind.CRAFT && s.item().equals("planks"))
                    .mapToInt(Step::count).sum();
            return new Step(Kind.CRAFT, "planks", Math.max(first.count(), Math.min(crafts, count(inventory, "#logs"))));
        }
        return first;
    }

    /** So many stones still missing are worth a bench for a better pickaxe. An estimate: it saves about ten ticks on each. */
    static final int WORTH = 16;

    /**
     * The first three stones become a stone pickaxe, as long as the pack holds the wood for it. It digs twice as fast as the
     * wooden one, which breaks after 59 stones. The step itself when that does not apply.
     */
    static Step better(Step step, List<Stack> inventory, Site site) {
        if (step.kind() != Kind.QUARRY || site.pickTier() != 1 || step.count() < WORTH) return step;
        int lacking = Math.max(0, 3 - count(inventory, "#stone"));
        var stock = new ArrayList<>(inventory);
        if (lacking > 0) stock.add(new Stack("cobblestone", lacking));
        var steps = plan("stone_pickaxe", 1, stock, site);
        if (steps.isEmpty() || steps.stream().anyMatch(s -> s.kind() != Kind.CRAFT)) return step;
        return lacking > 0 ? new Step(Kind.QUARRY, step.item(), lacking) : next(steps, inventory);
    }

    /** Ordered steps until {@code count} of {@code item} is carried. Empty when nothing is missing. */
    static List<Step> plan(String item, int count, List<Stack> inventory, Site site) {
        var sim = new Sim(inventory, site);
        try {
            sim.ensure(item, count, 0);
        } catch (Blocked blocked) {
            return List.of(new Step(Kind.FAIL, item, count, blocked.getMessage()));
        }
        return List.copyOf(sim.steps);
    }

    /**
     * Ordered steps until every wanted item is carried together. One trip gathers for the whole list: all of an ore is
     * mined on the first visit, so a set of armor is one descent and not four.
     */
    static List<Step> plan(List<Want> wants, List<Stack> inventory, Site site) {
        if (wants.size() == 1) return plan(wants.getFirst().item(), wants.getFirst().count(), inventory, site);
        try {
            var draft = new Sim(inventory, site);
            draft.all(wants);
            var sim = new Sim(inventory, site);
            for (var step : draft.steps) if (step.kind() == Kind.MINE) sim.bulk.merge(step.item(), step.count(), Integer::sum);
            for (var ore : List.copyOf(sim.bulk.keySet())) if (sim.pickTier() >= ORES.get(ore)) sim.mine(ore, 0);
            sim.all(wants);
            return List.copyOf(sim.steps);
        } catch (Blocked blocked) {
            return List.of(new Step(Kind.FAIL, wants.getFirst().item(), 1, blocked.getMessage()));
        }
    }

    static boolean met(List<Want> wants, List<Stack> inventory) {
        return wants.stream().allMatch(want -> count(inventory, want.item()) >= want.count());
    }

    /** How many of the wanted items are carried, never counting more than was asked. */
    static int held(List<Want> wants, List<Stack> inventory) {
        return wants.stream().mapToInt(want -> Math.min(want.count(), count(inventory, want.item()))).sum();
    }

    /** Ore still to be mined, the slow and dangerous part of any order. */
    static int ore(List<Step> steps) {
        return steps.stream().filter(s -> s.kind() == Kind.MINE).mapToInt(Step::count).sum();
    }

    /** The wants that can still be finished together once {@code failed} has been given up, in their given order. */
    static List<Want> without(List<Want> wants, List<Stack> inventory, Site site, Step failed) {
        var kept = new ArrayList<Want>();
        for (var want : wants) {
            kept.add(want);
            if (plan(kept, inventory, site).stream().anyMatch(s -> s.kind() == Kind.FAIL
                    || s.kind() == failed.kind() && s.item().equals(failed.item()))) kept.removeLast();
        }
        return List.copyOf(kept);
    }

    /** A planning dead end. Never thrown out of this class. */
    private static final class Blocked extends RuntimeException {
        Blocked(String reason) { super(reason, null, false, false); }
    }

    /**
     * The plan in words for a reply, such as "chop wood, quarry stone and craft it". Gathering steps come first in
     * plan order; the step that makes the item comes last. Intermediate crafting (tables, tools) goes unsaid.
     */
    static String summary(List<Step> steps, int count) {
        if (steps.isEmpty()) return "";
        var last = steps.getLast();
        var words = new ArrayList<String>();
        for (var step : steps) {
            String word = switch (step.kind()) {
                case CHOP -> "chop wood";
                case QUARRY -> "quarry stone";
                case MINE -> step.item().equals("diamond") ? "go mining for diamonds" : "mine " + ItemNames.label(step.item(), 2);
                case SMELT -> step == last || step.item().equals(last.item()) ? null : "smelt " + ItemNames.label(step.item(), 2);
                case CRAFT, FAIL -> null;
            };
            if (word != null && !words.contains(word)) words.add(word);
        }
        String object = count == 1 ? " it" : " them";
        String final_ = switch (last.kind()) {
            case CRAFT -> "craft" + object;
            case SMELT -> "smelt" + object;
            default -> null;
        };
        if (final_ != null) words.add(final_);
        if (words.size() == 1) return words.getFirst();
        return String.join(", ", words.subList(0, words.size() - 1)) + " and " + words.getLast();
    }

    private static final class Sim {
        final Map<String, Integer> stock = new LinkedHashMap<>();
        final List<Step> steps = new ArrayList<>();
        /** Whole-list ore totals, taken in full by the first visit. */
        final Map<String, Integer> bulk = new LinkedHashMap<>();
        final Site site;
        boolean furnacePlaced;

        Sim(List<Stack> inventory, Site site) {
            this.site = site;
            for (var s : inventory) if (s.count() > 0 && !s.id().contains(":")) stock.merge(s.id(), s.count(), Integer::sum);
        }

        int count(String group) {
            int n = 0;
            for (var e : stock.entrySet()) if (member(group, e.getKey())) n += e.getValue();
            return n;
        }

        int pickTier() {
            int tier = site.pickTier();
            for (var e : stock.entrySet()) if (e.getValue() > 0 && e.getKey().endsWith("_pickaxe"))
                tier = Math.max(tier, FieldTools.tier(e.getKey()));
            return tier;
        }

        /** Remove {@code n} of a group, largest holdings first. Returns the species consumed most, for planks. */
        String consume(String group, int n) {
            String main = null;
            while (n > 0) {
                String best = null;
                for (var e : stock.entrySet())
                    if (e.getValue() > 0 && member(group, e.getKey()) && (best == null || e.getValue() > stock.get(best)))
                        best = e.getKey();
                if (best == null) throw new Blocked("lost track of " + group);
                if (main == null) main = best;
                int take = Math.min(n, stock.get(best));
                stock.merge(best, -take, Integer::sum);
                n -= take;
            }
            return main;
        }

        void add(String id, int n) { stock.merge(id, n, Integer::sum); }

        void step(Step step) {
            steps.add(step);
            if (steps.size() > MAX_STEPS) throw new Blocked("that is too much work for one order");
        }

        /** A later item may use up an earlier one, such as the sticks inside a torch, so check the whole list again. */
        void all(List<Want> wants) {
            for (int round = 0; round < 8; round++) {
                for (var want : wants) ensure(want.item(), want.count(), 0);
                if (wants.stream().allMatch(want -> count(want.item()) >= want.count())) return;
            }
            throw new Blocked("couldn't line up everything on that list");
        }

        void mine(String ore, int missing) {
            Integer total = bulk.remove(ore);
            int n = total == null ? missing : Math.max(missing, total);
            step(new Step(Kind.MINE, ore, n));
            add(ore, n);
        }

        void ensure(String want, int n, int depth) {
            if (count(want) >= n) return;
            if (depth > 12) throw new Blocked("the recipe chain for " + ItemNames.label(want, 2) + " is too long");
            int missing = n - count(want);
            if (want.equals(ItemNames.LOGS) || want.equals("#logs")) {
                step(new Step(Kind.CHOP, ItemNames.LOGS, missing));
                add("oak_log", missing);
                return;
            }
            String family = CraftPlan.logFamily(want);
            if (want.startsWith("log:") || want.endsWith("_log") && family != null && OVERWORLD.contains(family)) {
                String species = want.startsWith("log:") ? want.substring(4) : family;
                if (!OVERWORLD.contains(species)) throw new Blocked("I can't fell " + species.replace('_', ' ') + " here");
                step(new Step(Kind.CHOP, species + "_log", missing));
                add(species + "_log", missing);
                return;
            }
            if (want.equals(ItemNames.PLANKS) || want.equals("#planks")) {
                int times = Math.ceilDiv(missing, 4);
                ensure(ItemNames.LOGS, times, depth + 1);
                String log = consume(ItemNames.LOGS, times);
                add(CraftPlan.logFamily(log) + "_planks", times * 4);
                step(new Step(Kind.CRAFT, "planks", times));
                return;
            }
            if (want.equals("#stone")) {
                ensure("cobblestone", missing + count("cobblestone"), depth + 1);
                return;
            }
            if (want.equals("#coal")) {
                ensure("charcoal", missing + count("charcoal"), depth + 1);
                return;
            }
            if (want.equals(ItemNames.FOOD) || want.equals("#slabs"))
                throw new Blocked("I don't have a survival recipe for " + ItemNames.label(want, 2) + " on request yet");
            if (want.equals("cobblestone")) {
                needPick(1, depth);
                // A new pickaxe may have taken some of the stones that are there.
                missing = n - count(want);
                step(new Step(Kind.QUARRY, "cobblestone", missing));
                add("cobblestone", missing);
                return;
            }
            var ore = ORES.get(want);
            if (ore != null) {
                if (ore > 0) needPick(ore, depth);
                mine(want, missing);
                return;
            }
            var input = SMELTED.get(want);
            if (input != null) {
                smelt(want, input, missing, depth);
                return;
            }
            String recipe = CraftPlan.recipeFor(want);
            if (recipe == null) throw new Blocked("I don't have a survival route for " + ItemNames.label(want, 2) + " yet");
            craft(recipe, want, missing, depth);
        }

        void needPick(int tier, int depth) {
            if (pickTier() >= tier) return;
            String tool = switch (tier) {
                // Nobody looks for a tree with the stones for a pickaxe in the pack.
                case 1 -> count("#stone") >= 3 ? "stone_pickaxe" : "wooden_pickaxe";
                case 2, 3 -> "stone_pickaxe";
                default -> "iron_pickaxe";
            };
            ensure(tool, count(tool) + 1, depth + 1);
        }

        void craft(String recipe, String output, int missing, int depth) {
            var bill = CraftPlan.bill(recipe, output)
                    .orElseThrow(() -> new Blocked("I don't know how to craft " + ItemNames.label(output, 2)));
            if (output.endsWith("_planks")) {
                // A specific plank needs logs of the same wood.
                int times = Math.ceilDiv(missing, bill.count());
                String family = "log:" + output.substring(0, output.length() - 7);
                ensure(family, times, depth + 1);
                consume(family, times);
                add(output, times * bill.count());
                step(new Step(Kind.CRAFT, recipe, times));
                return;
            }
            int remaining = Math.ceilDiv(missing, bill.count());
            while (remaining > 0) {
                int times = Math.min(64, remaining);
                boolean table = !CraftPlan.fits(recipe, 2);
                for (int round = 0; ; round++) {
                    if (round > 6) throw new Blocked("couldn't line up the ingredients for " + ItemNames.label(output, 2));
                    if (table && !site.table() && count("crafting_table") == 0) ensure("crafting_table", 1, depth + 1);
                    for (var input : bill.inputs().entrySet()) ensure(group(input.getKey()), input.getValue() * times, depth + 1);
                    boolean ready = !table || site.table() || count("crafting_table") > 0;
                    for (var input : bill.inputs().entrySet())
                        ready &= count(group(input.getKey())) >= input.getValue() * times;
                    if (ready) break;
                }
                for (var input : bill.inputs().entrySet()) consume(group(input.getKey()), input.getValue() * times);
                add(output, times * bill.count());
                step(new Step(Kind.CRAFT, recipe, times));
                remaining -= times;
            }
        }

        void smelt(String recipe, String input, int missing, int depth) {
            int left = missing;
            while (left > 0) {
                int n = Math.min(64, left);
                for (int round = 0; ; round++) {
                    if (round > 6) throw new Blocked("couldn't line up a furnace load for " + ItemNames.label(recipe, 2));
                    boolean kiln = site.furnace() || furnacePlaced || count("furnace") > 0;
                    if (!kiln) ensure("furnace", 1, depth + 1);
                    ensure(input, n, depth + 1);
                    int heat = SmeltPlan.COOK_TICKS * n - fuelHeat(recipe);
                    if (heat > 0) ensure(ItemNames.PLANKS, count(ItemNames.PLANKS) + Math.ceilDiv(heat, 300), depth + 1);
                    boolean kilnNow = site.furnace() || furnacePlaced || count("furnace") > 0;
                    if (kilnNow && count(input) >= n && SmeltPlan.COOK_TICKS * n <= fuelHeat(recipe)) break;
                }
                if (!site.furnace() && !furnacePlaced) {
                    // The carried furnace is set down once and stays where it was placed.
                    consume("furnace", 1);
                    furnacePlaced = true;
                }
                consume(input, n);
                burn(recipe, SmeltPlan.COOK_TICKS * n);
                add(recipe, n);
                step(new Step(Kind.SMELT, recipe, n));
                left -= n;
            }
        }

        int fuelHeat(String recipe) {
            int coal = count("coal") + (recipe.equals("charcoal") ? 0 : count("charcoal"));
            return coal * 1600 + count(ItemNames.PLANKS) * 300;
        }

        void burn(String recipe, int heat) {
            while (heat > 0 && count("coal") > 0) { consume("coal", 1); heat -= 1600; }
            while (heat > 0 && !recipe.equals("charcoal") && count("charcoal") > 0) { consume("charcoal", 1); heat -= 1600; }
            while (heat > 0) { consume(ItemNames.PLANKS, 1); heat -= 300; }
        }

        private static String group(String key) {
            return key.equals("#planks") ? ItemNames.PLANKS : key;
        }
    }
}
