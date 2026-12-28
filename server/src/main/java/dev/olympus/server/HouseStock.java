package dev.olympus.server;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * What lies in the houses of the crew and pays for a new one, see {@link HomeStores}. Until the 26th of December that was only the finished blocks of the
 * plan: with 192 cobblestone and 128 logs next door the crew made wooden pickaxes, dug a pit for its bricks and felled trees for its boards. Now it is all
 * that the blocks are made from as well, the coal for the fire, and a tool for whoever has none. Pure, unit tested.
 */
final class HouseStock {
    /** Pieces of a kind that one takes along when there are as many. Fewer would send half the crew to one box. */
    static final int STACK = 64;
    /** Coal is no reason for a walk of its own. Whoever is there takes it along. */
    static final List<String> COALS = List.of("coal", "charcoal"), TOOLS = List.of("axe", "pickaxe", "shovel");

    /** Fewer pieces than this are no reason for a walk. */
    static final int FEW = 16;
    /** Blocks of the house that are laid next, some 600 ticks of a full crew. A visit takes 300 to 700. */
    static final int NEXT = 300;

    private HouseStock() {}

    /**
     * All that this bill can use, and how much of each: its blocks, what is halfway to them, and what those are made from.
     * @param made the way to these blocks with nothing in stock
     */
    static Map<String, Integer> uses(Map<String, Integer> bill, SchematicMaterials.Plan made) {
        var uses = new HashMap<String, Integer>();
        bill.forEach((item, count) -> { if (count > 0) uses.put(item, count); });
        parts(made).forEach((item, count) -> uses.merge(item, count, Math::max));
        // Earth is dug beside the site.
        for (var earth : List.of("dirt", "grass_block")) uses.remove(earth);
        return uses;
    }

    /** What is gathered and what is made on the way of a plan. */
    static Map<String, Integer> parts(SchematicMaterials.Plan plan) {
        var parts = new HashMap<>(plan.gather());
        for (var step : plan.steps()) parts.merge(step.recipe().output(), step.batches() * step.recipe().count(), Integer::sum);
        return parts;
    }

    /** Pieces of coal for so many pieces in the fire. */
    static int coals(int pieces) { return Math.ceilDiv(pieces, SmeltPlan.LEAST); }

    /**
     * What one takes along: a stack of each kind, and more only where the crew's shares are larger, up to a full pack, or where a handful would stay behind. So
     * nobody walks there for a handful, and there are not more visitors than loads.
     * @param open pieces that nobody has or is out for, in the order in which the house needs them, @param there what lies in the houses
     */
    static LinkedHashMap<String, Integer> load(Map<String, Integer> open, Map<String, Integer> there, int crew) {
        var load = new LinkedHashMap<String, Integer>();
        int stacks = 0;
        for (var e : open.entrySet()) {
            int left = Math.min(e.getValue(), there.getOrDefault(e.getKey(), 0));
            if (left <= 0 || stacks >= HouseTrip.LOAD) continue;
            int due = Math.min(left, Math.max(STACK, Math.ceilDiv(left, Math.max(1, crew))));
            due = Math.min(left - due < FEW ? left : due, STACK * (HouseTrip.LOAD - stacks));
            stacks += Math.ceilDiv(due, STACK);
            load.put(e.getKey(), due);
        }
        return load;
    }

    /**
     * What of these is worth the walk now. At a lodge with everything in its store 24 of 28 visits brought one to eleven pieces, a board that had gone into a pillar or
     * a log that was sawn, and each took one builder 200 to 500 ticks. At another one with 650 cells of ground in the way two went for 64 logs each, and
     * a third one for six, while the crew had wood for all that it could lay before the ground was gone.
     * @param open what nobody has or brings, changed here, @param lacks what the packs do not have for the next blocks, @param ground it wants more hands than it has
     */
    static void rest(Map<String, Integer> open, java.util.Set<String> lacks, boolean ground) {
        // Stones take a long time in the fire after that. What has been in the fire already saves that time only when it is there for the first courses: at two lodges
        // of the 26th cells for bricks and glass were free from tick 400 on, and the ground wanted hands until 2,800.
        if (ground) open.keySet().removeIf(item -> !lacks.contains(item) && !ToolWood.rock(item) && SmeltPlan.product(item) == null);
    }

    /** Free slots for a visit: a full load and the few that stay empty for whatever is picked up on the way. */
    static final int ROOM = HouseTrip.LOAD;

    static boolean roomy(int free) { return free >= ROOM; }

    /** Whether somebody walks to a house for this. */
    static boolean stocked(Map<String, Integer> goods) { return goods.entrySet().stream().filter(e -> pays(e.getKey())).mapToInt(Map.Entry::getValue).sum() >= FEW; }

    static boolean little(Map<String, Integer> load) { return load.values().stream().mapToInt(Integer::intValue).sum() < FEW; }

    /**
     * Whether so little waits until the wall takes it, or until the one is back who is out for the same. Seven went one after the other for one to thirteen boards
     * each while somebody with 155 of them could not get out of the water. @param coming kinds that somebody is out for, or on the way home with
     */
    static boolean waits(Map<String, Integer> load, java.util.Set<String> lacks, java.util.Set<String> coming) {
        return little(load) && load.keySet().stream().noneMatch(item -> lacks.contains(item) && !coming.contains(item));
    }

    /**
     * Whether somebody who is out for this kind can be told that there is enough of it: not while the rest of it lies at home and the next visit is still due.
     * Three were called back from the trees with five logs, for 44 logs at home that nobody was out for. @param visit what the next one takes who goes there
     */
    static boolean brought(String item, Map<String, Integer> visit) { return !visit.containsKey(item); }

    /**
     * Whether this visit helps a cell. At the lodge r3-n102-full somebody gave a cell for a furnace back and brought 36 stairs.
     * @param visit what the next one takes who goes there, @param part whether a piece is good for the cell, or for what it is made of
     */
    static boolean helps(Map<String, Integer> visit, java.util.function.Predicate<String> part) { return visit.keySet().stream().anyMatch(part); }

    /** Whoever goes for so little takes half a stack along, as far as the wall still takes the kind, so that nobody has to go again. */
    static void fill(Map<String, Integer> load, Map<String, Integer> there, Map<String, Integer> wall) {
        if (little(load)) load.replaceAll((item, count) -> Math.max(count, Math.min(STACK / 2, Math.min(there.getOrDefault(item, 0), wall.getOrDefault(item, 0)))));
    }

    /**
     * Whether a load of raw material begins at a store. Four with a load of 24 logs each went to the same box for the last two logs in it, for 600 ticks, and to the
     * trees after that. @param there what the others who are out leave of it
     */
    static boolean worth(int there, int load) { return there > 0 && there >= Math.min(load, FEW); }

    /** What so many visits for one stack each bring out of these, the largest stacks first. */
    static Map<String, Integer> visits(Map<String, Integer> goods, int visits) {
        var brought = new HashMap<String, Integer>();
        var left = new java.util.TreeMap<>(goods);
        left.keySet().removeIf(item -> !pays(item));
        for (int i = 0; i < visits && !left.isEmpty(); i++) {
            String most = java.util.Collections.max(left.entrySet(), Map.Entry.comparingByValue()).getKey();
            int count = Math.min(STACK, left.get(most));
            brought.merge(most, count, Integer::sum);
            if (left.merge(most, -count, Integer::sum) <= 0) left.remove(most);
        }
        return brought;
    }

    /**
     * The best tool there of a kind that this one has none of, or only a wooden one.
     * @param level of the own tool of a kind, zero without one
     */
    static List<String> tools(Map<String, Integer> there, ToIntFunction<String> level) {
        return TOOLS.stream().filter(kind -> level.applyAsInt(kind) <= 1).map(kind -> there.keySet().stream().filter(item -> item.endsWith("_" + kind) && there.get(item) > 0
                && FieldTools.rank(item) > Math.max(1, level.applyAsInt(kind))).max(java.util.Comparator.comparingInt(FieldTools::rank)).orElse(null)).filter(java.util.Objects::nonNull).toList();
    }

    /**
     * Whether what lies in the houses comes before this load. What goes into the fire or comes out of it is first, and so is a furnace for it: with logs in a
     * house of the crew none of seven with 60 to 231 stones and wood enough made one, for 1,700 ticks, until the last of the logs was spoken for. Only what
     * this load would burn is quicker from there, if it lies there ready.
     * @param load the next one of the plan, @param tool it is a furnace for the fire of the site, @param there what lies in the houses and nobody is out for,
     * @param open what the wall takes and no pack has
     */
    static boolean before(SupplyPlan.Load load, boolean tool, Map<String, Integer> held, Map<String, Integer> there, Map<String, Integer> open) {
        if (load.work() != SupplyPlan.Work.SMELT) return !tool || burnt(burns(held, open), there, open);
        return load.count() > 0 && SmeltPlan.product(load.item()) instanceof SmeltPlan.Product made && burnt(java.util.Set.of(made.id()), there, open);
    }

    /** What this pack has raw pieces for and the wall lacks. */
    static java.util.Set<String> burns(Map<String, Integer> held, Map<String, Integer> open) {
        var burns = new java.util.HashSet<String>();
        open.forEach((item, count) -> {
            if (count > 0 && SmeltPlan.product(item) instanceof SmeltPlan.Product made && SiteKiln.raw(held, made) > 0) burns.add(made.id());
        });
        return burns;
    }

    /** All of this lies there out of the fire already, and no pack has it. Fourteen panes too many in a store kept nobody from the furnace. */
    static boolean burnt(java.util.Set<String> products, Map<String, Integer> there, Map<String, Integer> open) {
        return !products.isEmpty() && products.stream().allMatch(id -> Math.min(pieces(there, id), pieces(open, id)) >= SupplyPlan.PIECES);
    }

    private static int pieces(Map<String, Integer> goods, String product) {
        return goods.entrySet().stream().mapToInt(e -> SmeltPlan.product(e.getKey()) instanceof SmeltPlan.Product made && made.id().equals(product) ? made.pieces(e.getValue()) : 0).sum();
    }

    /** A house pays for a walk with this. Coal and tools go along with the rest. */
    static boolean pays(String item) { return !COALS.contains(item) && !tool(item); }

    private static boolean tool(String item) { return TOOLS.stream().anyMatch(kind -> item.endsWith("_" + kind)); }
}
