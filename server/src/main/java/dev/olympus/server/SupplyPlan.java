package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Plan;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SchematicMaterials.Routes;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * What a free hand of a building crew should bring next, in loads that are worth the way. Worked out from the open cells
 * and from what the crew has in its packs, its furnaces and on the way, each time somebody asks. Nothing is booked, so
 * nothing can go stale, and nobody has a fixed job: who asks gets the material that the crew has the smallest part of, so
 * that all of them come in at the same time.
 * Pure, unit tested. One plan goes through the bill at most nine times.
 */
final class SupplyPlan {
    enum Work { GATHER, SMELT, CRAFT }

    /** @param count of the item, on top of what the worker carries
     * @param quick a few pieces for blocks that can be laid at once. It comes straight back with them. */
    record Load(Work work, String item, int count, boolean quick, SchematicMaterials.Step quote) {
        Load(Work work, String item, int count, boolean quick) { this(work, item, count, quick, null); }
        Load(Work work, String item, int count) { this(work, item, count, false); }
    }

    /**
     * What the crew can count on at this moment.
     * @param here in the packs on the site and in its furnaces, @param packs the same with the packs of those who are away
     * @param back in the packs of those who were called back, @param coming what somebody is out for and still gets nearer to
     * @param quick the part of it that comes straight back, @param runners how many are out for such a part
     * @param out how many are looking for an item, whether they get nearer to it or not
     * @param kilns furnaces that the site may set up beside those it has
     */
    record Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
                 Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns) {}

    /** A load below this is not worth the way, unless nothing more is due. */
    static final int LEAST = 8;
    /** The most and the least that one brings for the blocks that wait for it now. */
    static final int HANDFUL = 16, FEW = 4;
    /** Ticks after which a promise that brings nothing nearer keeps nobody else from looking, too. */
    static final int PATIENCE = 400;
    /** One batch at a bench or in the furnaces. */
    private static final int STACK = 64;
    /** A tree gives five to eight logs. Of rock, sand and clay a person brings two stacks at a time, when that much is due. */
    static final int PACK = 128;
    private static final int TIMBER = 48, INGOTS = 16;
    /** Logs of one tree. The way to the grove and back takes as long as three trees, so nobody goes for a single one while more is due. */
    static final int TREE = 6;
    /** Part of a material that burns first and is therefore begun before the others. */
    private static final double HEAT = 0.25;

    private final Plan now, lacking, waits, soon, all, owed;
    private final Map<String, Integer> bill;
    private final Routes routes;
    private final String wood;
    /** The site wants furnaces for its own fire, and not only as blocks of the house. */
    private final boolean row;
    private final boolean cutWall;
    /** The raw material for the same, as if the crew had nothing yet. */
    private final Map<String, Integer> first, whole;
    private final Stock stock;
    private final int crew;

    /**
     * @param now what could be laid at once if it were here, @param soon what the next courses need
     * @param all what the whole building still needs, @param routes the ways to a material that are open today. Nobody is sent
     *            for what is shut
     * @param wood the kind for a box or a bench that takes any, or null
     */
    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes, String wood) {
        this(now, soon, all, stock, crew, routes, wood, false);
    }

    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes,
               String wood, boolean cutterHere) {
        this.crew = Math.max(1, crew);
        this.stock = stock;
        this.routes = routes;
        this.wood = wood;
        bill = now;
        // Keep actual layable items in bill. Only price the missing input, through the grid and furnace.
        cutWall = cutterHere && Stonecutting.oneWall(all, routes) && stock.packs.getOrDefault(Stonecutting.WALL, 0) == 0
                && stock.coming.getOrDefault(Stonecutting.WALL, 0) == 0 && stock.here.getOrDefault(Stonecutting.WALL, 0) == 0;
        if (cutWall) {
            now = Stonecutting.cutBill(now);
            soon = Stonecutting.cutBill(soon);
            all = Stonecutting.cutBill(all);
        }
        this.now = plan(now, sum(stock.here, stock.back));
        lacking = plan(now, sum(stock.packs, stock.quick));
        waits = plan(now, stock.packs);
        var counted = sum(stock.packs, stock.coming);
        // The fire takes longest, so its furnaces are part of the bill: one for each coal of pieces that nobody has burnt yet.
        int kilns = Math.min(stock.kilns, Math.ceilDiv(burns(plan(all, counted)), SmeltPlan.LEAST));
        row = kilns > 0;
        if (row) {
            all = sum(all, Map.of("furnace", kilns));
            soon = sum(soon, Map.of("furnace", kilns));
        }
        this.all = plan(all, counted);
        this.soon = soon.equals(all) ? this.all : plan(soon, counted);
        owed = plan(all, stock.packs);
        whole = plan(all, Map.of()).gather();
        first = this.soon == this.all ? whole : plan(soon, Map.of()).gather();
    }

    private Plan plan(Map<String, Integer> bill, Map<String, Integer> stock) {
        return SchematicMaterials.plan(bill, stock, routes, wood);
    }

    private static Map<String, Integer> sum(Map<String, Integer> one, Map<String, Integer> other) {
        var both = new HashMap<>(one);
        other.forEach((item, count) -> both.merge(item, count, Integer::sum));
        return both;
    }

    /** Whether the house still takes more of this raw material than the crew has in its packs. */
    boolean owed(String raw) { return owed.gather().containsKey(raw); }

    /** Raw material nobody has or brings yet. */
    Map<String, Integer> gather() { return all.gather(); }

    /** A PLACE fallback asks for an absolute pack count. Keep the crew's other clay costs in the estimate. */
    int wallClay(int held, int asked) {
        return cutWall ? Math.min(asked, held + all.gather().getOrDefault("clay_ball", 0)) : asked;
    }

    /**
     * Whether somebody out for a whole load should bring what it has of this: nothing on the site pays for any block that
     * could be laid now, nobody else is on the way back with enough, and no furnace has to work on it first.
     */
    boolean calls(String raw) {
        if (bill.keySet().stream().anyMatch(item -> pays(item, stock.here))) return false;
        var missing = plan(bill, sum(stock.here, stock.back));
        return missing.gather().containsKey(raw) && !fire(missing).contains(raw);
    }

    private boolean pays(String item, Map<String, Integer> held) {
        if (held.getOrDefault(item, 0) > 0) return true;
        var one = plan(Map.of(item, 1), held);
        return one.gather().isEmpty() && one.missing().isEmpty() && one.shut().isEmpty() && one.steps().stream().noneMatch(step -> step.recipe().kind() == Kind.SMELT);
    }

    /** How many blocks could be laid at once out of this pack, as it is. */
    int layable(Map<String, Integer> held) {
        return bill.entrySet().stream().mapToInt(e -> Math.min(e.getValue(), held.getOrDefault(e.getKey(), 0))).sum();
    }

    /** What has to go through a furnace first. */
    private static Set<String> fire(Plan part) {
        return part.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT).flatMap(step -> step.inputs().stream()).collect(Collectors.toSet());
    }

    private static int burns(Plan part) {
        return part.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT).mapToInt(SchematicMaterials.Step::batches).sum();
    }

    /** Pieces that still have to go into a furnace. */
    int smelting(String product) {
        return all.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT && step.recipe().output().equals(product))
                .mapToInt(SchematicMaterials.Step::batches).sum();
    }

    /**
     * The next load for somebody with this pack, or null when everything is covered. A few hands bring the little that
     * can be laid at once, so that the wall never stands still. All others go for whole loads, for the next courses first.
     * What the worker can make out of its own pack comes before another trip, and so does the fire, which takes longest.
     */
    Load next(Map<String, Integer> held, Predicate<Load> open) {
        return next(held, open, false);
    }

    Load next(Map<String, Integer> held, Predicate<Load> open, boolean vineLead) {
        return next(held, open, vineLead, null);
    }

    Load next(Map<String, Integer> held, Predicate<Load> open, boolean vineLead, SchematicMaterials.Step shears) {
        int vines = vineLead || shears != null ? vineLoad() : 0;
        UnaryOperator<Load> gather = candidate -> {
            if (open.test(candidate)) return candidate;
            if (vines <= 0 || !candidate.item().equals("moss_block")) return null;
            // Pay at the worker's grid first. Only the next dispatch with actual shears may claim the vine.
            if (!vineLead) {
                if (stock.coming.getOrDefault("shears", 0) > 0 || stock.out.getOrDefault("shears", 0) > 0
                        || SchematicMaterials.allocate(shears, held).affordable() < 1) return null;
                var tool = new Load(Work.CRAFT, "shears", 1, false, shears);
                return open.test(tool) ? tool : null;
            }
            var alternate = new Load(Work.GATHER, "vine", Math.min(candidate.count(), vines), true);
            return open.test(alternate) ? alternate : null;
        };
        var load = make(now, held, open, false);
        if (load == null && stock.runners < hands()) load = handful(gather);
        if (load == null) load = make(soon, held, open, false);
        if (load == null) load = make(all, held, open, true);
        if (load == null) load = fetch(soon, first, gather);
        if (load == null) load = make(all, held, open, false);
        if (load == null) load = fetch(all, whole, gather);
        return load == null ? again(gather) : load;
    }

    /** One small errand for the interchangeable part only. The whole plan already spent held and incoming vines. */
    private int vineLoad() {
        int missing = all.gather().getOrDefault("moss_block", 0);
        if (missing <= 0 || !routes.source("vine") || stock.out.getOrDefault("vine", 0) > 0
                || stock.coming.getOrDefault("vine", 0) > 0
                || stock.out.getOrDefault("moss_block", 0) > 0 && stock.coming.getOrDefault("moss_block", 0) == 0
                || routes.ways("mossy_cobblestone").stream().noneMatch(r -> "vine".equals(MossRecipes.plant(r)))) return 0;
        int runs = 0;
        for (var step : all.steps()) if (step.recipe().output().equals("mossy_cobblestone")
                && "moss_block".equals(MossRecipes.plant(step.recipe()))) runs += step.batches();
        int covered = stock.packs.getOrDefault("moss_block", 0) + stock.coming.getOrDefault("moss_block", 0);
        return Math.min(FEW, Math.min(missing, runs - covered));
    }

    /** Whether this pack holds something for the fire that the house still needs. */
    boolean burns(Map<String, Integer> held) { return make(all, held, load -> load.work() == Work.SMELT, true) != null; }

    /** Those who run for what is missing at the wall right now. */
    private int hands() { return Math.max(2, crew / 3); }

    /**
     * A few pieces of what the wall waits for and nobody has cut yet. Not what burns first: that cannot be laid when it is
     * here, and at the lodge eighteen hands walked twelve hundred ticks each for four sand while one brought eighty-four.
     */
    private Load handful(UnaryOperator<Load> gather) {
        var direct = new HashMap<>(lacking.gather());
        for (var step : lacking.steps()) if (step.recipe().kind() == Kind.SMELT)
            for (var input : step.inputs()) direct.merge(input, -step.batches(), Integer::sum);
        direct.values().removeIf(count -> count <= 0);
        var missing = direct.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry::getKey)).toList();
        for (var e : missing) {
            int left = owed.gather().getOrDefault(e.getKey(), 0);
            if (!room(e.getKey(), 0)) continue;
            int count = Math.clamp(Math.max(Math.ceilDiv(e.getValue(), hands()), Math.ceilDiv(left, loads(e.getKey()))), FEW, HANDFUL);
            // Most of a short trip is the way. As long as the house takes far more of it nobody walks for less than this.
            int worth = worth(e.getKey());
            if (all.gather().getOrDefault(e.getKey(), 0) >= 2 * worth) count = Math.max(count, worth);
            var load = gather.apply(new Load(Work.GATHER, e.getKey(), count, true));
            if (load != null) return load;
        }
        return null;
    }

    private static boolean timber(String item) { return item.endsWith("_log") || item.endsWith("_stem"); }
    private static int trees(int logs) { return Math.ceilDiv(logs, TREE) * TREE; }

    /** Loads of an item that the house still takes, whoever is out for them. */
    private int loads(String item) { return Math.max(1, Math.ceilDiv(owed.gather().getOrDefault(item, 0), Math.max(LEAST, worth(item)))); }

    /**
     * No more runners for one thing than it takes loads. Six logs for the last slabs are one trip, and whoever is free
     * takes the next thing on the bill. At the cottage of the 24th four looked for the same six logs and nobody dug a stone.
     */
    private boolean room(String item, int more) { return stock.out.getOrDefault(item, 0) < loads(item) + more; }

    /** Rock and sand come out fast once somebody stands there, and the second tree stands beside the first. */
    private static int worth(String item) {
        return item.equals("cobblestone") || item.equals("cobbled_deepslate") || FieldMaterials.source(item) ? HANDFUL : timber(item) ? 2 * TREE : FEW;
    }

    /**
     * Nothing else to do, and the wall waits for something that nobody has in the pack yet. Whoever is out for it may be
     * looking in the wrong direction, so one more goes, too. Never more than twice what is due.
     */
    private Load again(UnaryOperator<Load> gather) {
        for (var e : waits.gather().entrySet()) {
            // One fresh clay promise covers the cut. A stalled errand falls out of coming as usual.
            if (cutWall && e.getKey().equals("clay_ball") && !all.gather().containsKey("clay_ball")) continue;
            if (stock.coming.getOrDefault(e.getKey(), 0) >= 2 * e.getValue() || !room(e.getKey(), 1)) continue;
            int count = Math.min(HANDFUL, Math.max(FEW, Math.min(e.getValue(), worth(e.getKey()))));
            var load = gather.apply(new Load(Work.GATHER, e.getKey(), count, true));
            if (load != null) return load;
        }
        return null;
    }

    /** The last step toward the wall that this pack pays for. The size of the batch follows the whole building. */
    private Load make(Plan part, Map<String, Integer> held, Predicate<Load> open, boolean fire) {
        for (int i = part.steps().size() - 1; i >= 0; i--) {
            var recipe = part.steps().get(i).recipe();
            boolean kiln = row && recipe.output().equals("furnace");
            // The bark comes off at the wall, on the block that is laid.
            if (recipe.output().startsWith("stripped_")) continue;
            if (fire && recipe.kind() != Kind.SMELT && !kiln) continue;
            int due = runs(recipe);
            // Preserve the actual boards chosen for sticks. A new first-fit choice
            // can consume the very species reserved for the parent fence.
            var quote = recipe.output().equals("stick") && !recipe.table() ? part.steps().get(i) : null;
            var available = quote == null ? SchematicMaterials.allocate(recipe, held) : SchematicMaterials.allocate(quote, held);
            int runs = Math.min(available.affordable(), due);
            if (recipe.kind() == Kind.SMELT && recipe.output().equals("glass") && recipe.slots().size() == 1) {
                int load = SchematicMaterials.glassLoad(due, recipe.slots().getFirst(), held);
                if (load > 0) runs = due = load;
            }
            if (kiln) runs = Math.min(runs, kilns(held));
            int count = Math.min(STACK, runs * recipe.count());
            // One loader for each coal of pieces. The last odd stone does not send seven to the furnaces.
            if (recipe.kind() == Kind.SMELT && stock.out.getOrDefault(recipe.output(), 0) >= Math.max(1, Math.ceilDiv(due, SmeltPlan.LEAST))) continue;
            // Once all the clay is on site, two half loads in separate packs must not wait for another dig.
            boolean splitClay = recipe.kind() == Kind.SMELT && recipe.output().equals("brick")
                    && stock.here.getOrDefault("clay_ball", 0) >= due && !owed("clay_ball");
            if (runs < 1 || !kiln && !splitClay && quote == null && count < Math.min(LEAST, due * recipe.count())) continue;
            var load = new Load(recipe.kind() == Kind.SMELT ? Work.SMELT : Work.CRAFT, recipe.output(), count, false, quote);
            if (open.test(load)) return load;
        }
        return null;
    }

    /** Furnaces to make out of this rock: as many as the rest of it fills, a coal's worth each, and four at most in one go. */
    static int kilns(Map<String, Integer> held) {
        int rock = held.getOrDefault("cobblestone", 0), have = held.getOrDefault("furnace", 0);
        if (have == 0 && rock >= 12 && rock < 16) return 1;
        return Math.clamp((rock - 8 * have) / 16, 0, 4);
    }

    private int runs(Recipe recipe) {
        int runs = 0;
        for (var step : all.steps()) if (step.recipe().equals(recipe)) runs += step.batches();
        return runs;
    }

    private Load fetch(Plan part, Map<String, Integer> total, UnaryOperator<Load> gather) {
        // The smallest part covered first, then the most work, then the name, whatever order a map has. What burns for
        // another thousand ticks comes a little earlier than its turn. The panes of the cottage were the last thing to come.
        var fire = fire(part);
        var missing = part.gather().entrySet().stream().sorted(Comparator
                .comparingDouble((Map.Entry<String, Integer> e) -> -(double) e.getValue() / Math.max(e.getValue(), total.getOrDefault(e.getKey(), 0)) - (fire.contains(e.getKey()) ? HEAT : 0))
                .thenComparingLong(e -> -(long) e.getValue() * SchematicMaterials.gatherTicks(e.getKey()))
                .thenComparing(Map.Entry::getKey)).toList();
        for (var e : missing) {
            if (!room(e.getKey(), 0)) continue;
            var load = gather.apply(new Load(Work.GATHER, e.getKey(), load(e.getKey())));
            if (load != null) return load;
        }
        return null;
    }

    /**
     * A fair share of all the gathering that is left, by the time it takes and not by the piece, so that the last
     * loads come in together. No more than one can carry in one kind, and no few left over for somebody else's trip.
     */
    private int load(String item) {
        int due = Math.max(all.gather().getOrDefault(item, 0), soon.gather().getOrDefault(item, 0));
        long work = 0;
        for (var e : all.gather().entrySet()) work += (long) e.getValue() * SchematicMaterials.gatherTicks(e.getKey());
        int most = most(item);
        // Among those who are not out yet. By the whole crew the last ones would walk to the grove for a tree each.
        int free = Math.max(1, crew - stock.out.values().stream().mapToInt(Integer::intValue).sum());
        int share = (int) Math.clamp(work / free / SchematicMaterials.gatherTicks(item), Math.min(most, Math.max(LEAST, worth(item))), most);
        if (timber(item)) share = Math.min(most, trees(Math.max(share, worth(item))));
        return due - share < LEAST && due <= most ? due : Math.min(due, share);
    }

    /**
     * Wood for the fire under so many pieces, when nobody on the site has any. The same way brings two trees for the house.
     * Null when the house takes none: then one tree near the site has to do.
     */
    Load kindling(int pieces) {
        int due = wood == null ? 0 : all.gather().getOrDefault(wood, 0);
        return due <= 0 ? null : new Load(Work.GATHER, wood, trees(Math.ceilDiv(SmeltPlan.boards(pieces), 4) + Math.min(due, worth(wood))));
    }

    static int most(String item) {
        return timber(item) ? TIMBER : item.endsWith("_ingot") ? INGOTS : PACK;
    }
}
