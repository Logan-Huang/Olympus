package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Kind;
import dev.olympus.server.SchematicMaterials.Plan;
import dev.olympus.server.SchematicMaterials.Recipe;
import dev.olympus.server.SchematicMaterials.Routes;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * What a free hand of a building crew should bring next, in loads that are worth the way. Worked out from the open cells
 * and from what the crew has in its packs, its furnaces and on the way, each time somebody asks. Nothing is booked, so
 * nothing can go stale, and nobody has a fixed job: who asks gets the material that the crew has the smallest part of, so
 * that all of them come in at the same time.
 * Pure, unit tested. One plan goes through the bill at most eight times.
 */
final class SupplyPlan {
    enum Work { GATHER, SMELT, CRAFT }

    /** @param count of the item, on top of what the worker carries
     * @param quick a few pieces for blocks that can be laid at once. It comes straight back with them. */
    record Load(Work work, String item, int count, boolean quick) {
        Load(Work work, String item, int count) { this(work, item, count, false); }
    }

    /**
     * What the crew can count on at this moment.
     * @param here in the packs on the site and in its furnaces, @param packs the same with the packs of those who are away
     * @param back in the packs of those who were called back, @param coming what somebody is out for and still gets nearer to
     * @param quick the part of it that comes straight back, @param runners how many are out for such a part
     * @param out how many are looking for an item, whether they get nearer to it or not
     * @param kilns furnaces that the site may set up beside those it has, @param empty how many of those it has stand empty
     * @param sent those of {@code out} on whom the crew still counts, @param most how many can be at an item at once, where that is limited
     */
    record Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
                 Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most) {
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns) { this(here, packs, back, coming, quick, runners, out, kilns, 0, sent(out, coming), Map.of()); }
        private static Map<String, Sent> sent(Map<String, Integer> out, Map<String, Integer> coming) {
            return out.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> new Sent(e.getValue(), coming.getOrDefault(e.getKey(), 0))));
        }
        private Sent at(String item) { return sent.getOrDefault(item, Sent.NONE); }
        private int most(String item) { return most.getOrDefault(item, Integer.MAX_VALUE); }
    }

    /** How many are out for an item, and the pieces that they still bring beside those in their packs. */
    record Sent(int heads, int pieces) {
        static final Sent NONE = new Sent(0, 0);
        Sent and(Sent other) { return new Sent(heads + other.heads, pieces + other.pieces); }
    }

    /** A load below this is not worth the way, unless nothing more is due. */
    static final int LEAST = 8;
    /** The most and the least that one brings for the blocks that wait for it now. */
    static final int HANDFUL = 16, FEW = 4;
    /** Ticks after which a promise that brings nothing nearer keeps nobody else from looking, too. */
    static final int PATIENCE = 400;
    /** Boards on the site from which on nobody walks to the trees for the fire, and ticks for which that holds: as many as the walk takes. */
    static final int PLENTY = 100, STOCKED = 1200;
    /** One batch at a bench or in the furnaces. */
    private static final int STACK = 64;
    /** A tree gives five to eight logs. Of rock, sand and clay a person brings two stacks at a time, when that much is due. */
    static final int PACK = 128;
    private static final int TIMBER = 48, INGOTS = 16;
    /**
     * Out of a pit one brings between these. The way and the stair cost 1,500 to 2,500 ticks and a stone twelve to twenty-three: at the
     * cottage of the 25th six walks for sixteen each took 18,000 ticks, and the wall waited for thirteen stones twice.
     */
    private static final int STAIR = 32, DUG = 64;
    private static final String STONE = "cobblestone";
    /** Logs of one tree. The way to the grove and back takes as long as three trees, so nobody goes for a single one while more is due. */
    static final int TREE = 6;
    /** Ticks in the fire for one piece, with as many furnaces as an ordinary house has at work. */
    private static final int HEAT = 200 / 8;

    private final Plan now, lacking, waits, soon, all, owed, next;
    private final Map<String, Integer> bill, courses, whole;
    private final Routes routes;
    private final String wood;
    /** The site wants furnaces for its own fire, and not only as blocks of the house. */
    private final boolean row;
    private final Stock stock;
    private final int crew;
    private final GatherPace pace;
    private Map<String, Integer> fair, fetched;

    /**
     * @param now what could be laid at once if it were here, @param soon what the next courses need
     * @param all what the whole building still needs, @param routes the ways to a material that are open today. Nobody is sent
     *            for what is shut
     * @param wood the kind for a box or a bench that takes any, or null
     */
    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes, String wood) {
        this(now, soon, all, stock, crew, routes, wood, new GatherPace());
    }

    /** @param pace ticks that this crew needs for one piece */
    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes, String wood, GatherPace pace) {
        this.pace = pace;
        this.crew = Math.max(1, crew);
        this.stock = stock;
        this.routes = routes;
        this.wood = wood;
        bill = now;
        courses = soon;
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
        whole = all;
        this.all = plan(all, counted);
        this.soon = soon.equals(all) ? this.all : plan(soon, counted);
        owed = plan(all, stock.packs);
        next = soon.equals(all) ? owed : plan(soon, stock.packs);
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

    /** Pieces that only a pickaxe gets out of the ground and that nobody has in the pack yet. */
    int rock() { return owed.gather().entrySet().stream().filter(e -> ToolWood.rock(e.getKey())).mapToInt(Map.Entry::getValue).sum(); }

    /** Raw material nobody has or brings yet. */
    Map<String, Integer> gather() { return all.gather(); }

    /**
     * Whether somebody out for a whole load should bring what it has of this: nothing on the site pays for any block that
     * could be laid now, nobody else is on the way back with enough, and no furnace has to work on it first.
     */
    boolean calls(String raw) {
        if (bill.keySet().stream().anyMatch(item -> pays(item, stock.here))) return false;
        var missing = plan(bill, sum(stock.here, stock.back));
        return missing.gather().containsKey(raw) && !fire(missing).contains(raw);
    }

    /**
     * One line for the log about a wall that does not grow: the open blocks that nothing on the site pays for, the raw
     * material that is missing for them, and how much of it somebody is out for.
     * @param fire pieces in the furnaces. The plan counts on them, but no block can be laid of them yet
     */
    String shortage(Map<String, Integer> fire) {
        var here = without(fire);
        var open = new java.util.TreeMap<String, Integer>();
        bill.forEach((item, count) -> { if (!pays(item, here)) open.put(item, count); });
        var raw = new java.util.TreeMap<>(plan(open, stock.here).gather());
        var way = new java.util.TreeMap<String, Integer>();
        raw.keySet().forEach(item -> way.put(item, stock.coming.getOrDefault(item, 0)));
        return "open=" + bill.size() + " short=" + open + " raw=" + raw + " coming=" + way;
    }

    /** What has to come out of the fire for the blocks that could be laid now. One plan.
     * @param fire pieces in the furnaces, as for {@link #shortage} */
    Set<String> hurry(Map<String, Integer> fire) {
        return plan(bill, without(fire)).steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT).map(step -> step.recipe().output()).collect(Collectors.toSet());
    }

    private Map<String, Integer> without(Map<String, Integer> fire) {
        var here = new HashMap<>(stock.here);
        fire.forEach((item, count) -> here.merge(item, -count, (a, b) -> Math.max(0, a + b)));
        here.values().removeIf(count -> count <= 0);
        return here;
    }

    /**
     * Whether these can leave a pack until a pillar is down again. Nobody has to fetch anything for the house instead, and the pack
     * still pays for the block that its owner is about to lay. One plan, and one more the first time.
     * @param held the pack, @param item what goes into the wall, or null
     */
    boolean lends(Map<String, Integer> taken, Map<String, Integer> held, String item) {
        var rest = new HashMap<>(held);
        taken.forEach((kind, count) -> rest.merge(kind, -count, Integer::sum));
        rest.values().removeIf(count -> count <= 0);
        if (item != null && pays(item, held) && !pays(item, rest)) return false;
        if (fetched == null) fetched = plan(whole, stock.here).gather();
        return plan(whole, without(taken)).gather().equals(fetched);
    }

    /** Pieces of this raw material that the blocks which could be laid now still lack, whether it has to burn first or not. What comes back already counts. */
    int lacks(String raw) { return plan(bill, sum(stock.here, stock.back)).gather().getOrDefault(raw, 0); }

    /**
     * Whether somebody who digs for stone goes home with so much of it instead of digging on: the wall lacks some, and either nothing
     * has been laid for a while, or this is the first load and the house has had none yet.
     */
    static boolean enough(int lacks, int brought, boolean still, boolean first) {
        return lacks > 0 && (still && brought >= Math.min(lacks, HANDFUL) || first && brought >= 2 * HANDFUL);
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

    /** Which of the open blocks this pack has pieces for. */
    List<String> lays(Map<String, Integer> held) {
        return bill.entrySet().stream().filter(e -> e.getValue() > 0 && held.getOrDefault(e.getKey(), 0) > 0).map(Map.Entry::getKey).sorted().toList();
    }

    /** What has to go through a furnace first. */
    private static Set<String> fire(Plan part) {
        return part.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT).flatMap(step -> step.inputs().stream()).collect(Collectors.toSet());
    }

    private static int burns(Plan part) {
        return part.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT).mapToInt(SchematicMaterials.Step::batches).sum();
    }

    /** Pieces of a raw material that the house takes through a furnace and that nobody has yet. */
    int burnt(String raw) {
        return owed.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT && step.inputs().contains(raw)).mapToInt(SchematicMaterials.Step::batches).sum();
    }

    /** Whether so many can go into the fire while the wall still has enough of them for what is open now. */
    boolean spares(String item, int count) { return stock.here.getOrDefault(item, 0) - count >= bill.getOrDefault(item, 0); }

    /** Boards in the packs at the site beyond what the next courses take, a log as four of them. One plan. */
    int firewood() {
        int here = stock.here.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum();
        return here - plan(courses, Map.of()).gather().entrySet().stream().filter(e -> timber(e.getKey())).mapToInt(e -> 4 * e.getValue()).sum();
    }

    /**
     * What this pack holds too little of for one turn at the bench, out of a recipe of this one material that the house still needs, and
     * how many the turn takes. Null when there is none. Goes through the steps of the plan once.
     */
    Map.Entry<String, Integer> rest(Map<String, Integer> held) {
        for (var step : all.steps()) {
            if (step.recipe().kind() != Kind.CRAFT) continue;
            var slots = step.recipe().slots().stream().filter(slot -> !slot.isEmpty()).toList();
            for (String item : slots.getFirst()) if (held.getOrDefault(item, 0) > 0 && held.get(item) < slots.size() && slots.stream().allMatch(slot -> slot.contains(item)))
                return Map.entry(item, slots.size());
        }
        return null;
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
        var load = make(now, held, open, false);
        if (load == null && stock.runners < hands()) load = handful(open);
        if (load == null) load = make(soon, held, open, false);
        if (load == null) load = make(all, held, open, true);
        if (load == null) load = fetch(next, open);
        if (load == null) load = make(all, held, open, false);
        if (load == null) load = fetch(owed, open);
        return load == null ? again(open) : load;
    }

    /** What this pack can do for the fire: something burns, or a furnace is made for it. */
    Load fire(Map<String, Integer> held, Predicate<Load> open) {
        return next(held, open.and(load -> load.work() == Work.SMELT || load.item().equals("furnace")));
    }

    /** Whether this pack holds something for the fire that the house still needs. */
    boolean burns(Map<String, Integer> held) { return make(all, held, load -> load.work() == Work.SMELT, true) != null; }

    /** Those who run for what is missing at the wall right now. */
    private int hands() { return Math.max(2, crew / 3); }

    /**
     * A few pieces of what the wall waits for and nobody has cut yet. Not what burns first: that cannot be laid when it is
     * here, and at the lodge eighteen hands walked twelve hundred ticks each for four sand while one brought eighty-four.
     */
    private Load handful(Predicate<Load> open) {
        var direct = new HashMap<>(lacking.gather());
        for (var step : lacking.steps()) if (step.recipe().kind() == Kind.SMELT)
            for (var input : step.inputs()) direct.merge(input, -step.batches(), Integer::sum);
        direct.values().removeIf(count -> count <= 0);
        var missing = direct.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry::getKey)).toList();
        for (var e : missing) {
            int left = owed.gather().getOrDefault(e.getKey(), 0);
            if (e.getKey().equals(STONE)) {
                var stone = stone();
                if (stone != null && open.test(stone)) return stone;
                continue;
            }
            if (!room(e.getKey(), 0)) continue;
            int count = Math.clamp(Math.max(Math.ceilDiv(e.getValue(), hands()), Math.ceilDiv(left, loads(e.getKey()))), FEW, HANDFUL);
            // Most of a short trip is the way. As long as the house takes far more of it nobody walks for less than this.
            int worth = worth(e.getKey());
            if (all.gather().getOrDefault(e.getKey(), 0) >= 2 * worth) count = Math.max(count, worth);
            var load = new Load(Work.GATHER, e.getKey(), count, true);
            if (open.test(load)) return load;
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
     * looking in the wrong direction, so one more goes, too. Never more than twice what is due. Nobody has to look for stone: a pit
     * leads to it anywhere, and whoever does not get there counts no more after a while.
     */
    private Load again(Predicate<Load> open) {
        for (var e : waits.gather().entrySet()) {
            if (e.getKey().equals(STONE) || stock.coming.getOrDefault(e.getKey(), 0) >= 2 * e.getValue() || !room(e.getKey(), 1)) continue;
            var load = new Load(Work.GATHER, e.getKey(), Math.min(HANDFUL, Math.max(FEW, Math.min(e.getValue(), worth(e.getKey())))), true);
            if (open.test(load)) return load;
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
            int runs = Math.min(SchematicMaterials.allocate(recipe, held).affordable(), runs(recipe));
            if (kiln) runs = Math.min(runs, own(held));
            int count = Math.min(STACK, runs * recipe.count());
            // One loader for each coal of pieces. The last odd stone does not send seven to the furnaces.
            if (recipe.kind() == Kind.SMELT && stock.out.getOrDefault(recipe.output(), 0) >= Math.max(1, Math.ceilDiv(runs(recipe), SmeltPlan.LEAST))) continue;
            // Four stones are one craft of bricks, and with nothing in the fire they are worth it.
            boolean waited = recipe.kind() == Kind.SMELT && lacking.steps().stream().anyMatch(step -> step.recipe().equals(recipe));
            if (runs < 1 || !kiln && count < Math.min(waited ? PIECES : LEAST, runs(recipe) * recipe.count())) continue;
            var load = new Load(recipe.kind() == Kind.SMELT ? Work.SMELT : Work.CRAFT, recipe.output(), count);
            if (open.test(load)) return load;
        }
        return null;
    }

    /** Furnaces that this pack pays for and fills by itself. Whoever can make one does not wait for that of a mate. */
    int own(Map<String, Integer> held) {
        int sand = held.entrySet().stream().filter(e -> !e.getKey().equals(STONE)).mapToInt(e -> Math.min(e.getValue(), burnt(e.getKey()))).sum();
        int made = row ? kilns(held, sand, stock.empty, lacking.steps().stream().anyMatch(step -> step.recipe().kind() == Kind.SMELT)) : 0;
        // At a lodge of the 25th the first seventeen stones became two furnaces for sand, and the wall waited for bricks. Some of them have to burn.
        if (burnt(STONE) > 0) made = Math.min(made, Math.max(stock.empty + held.getOrDefault("furnace", 0) == 0 ? 1 : 0, (held.getOrDefault(STONE, 0) - PIECES) / SmeltPlan.ROCK));
        return made;
    }

    /** Furnaces for which four stones each are enough. Nothing burns in the first of them otherwise, and one craft of bricks takes four. */
    private static final int FIRST = 4, PIECES = 4;

    /** Pieces for so many furnaces. While the wall waits the first ones begin with one craft of bricks each. */
    private static int fills(int furnaces, boolean urgent) { return furnaces * (urgent && furnaces <= FIRST ? PIECES : SmeltPlan.LEAST); }

    /** Furnaces to make out of this rock: as many as the rest of it fills, and four at most in one go.
     * @param sand and whatever else in the pack goes into the fire beside the rock
     * @param empty those that stand empty at the site. They are filled first, so that something burns from the first load on
     * @param urgent the wall waits for the fire */
    static int kilns(Map<String, Integer> held, int sand, int empty, boolean urgent) {
        int rock = held.getOrDefault("cobblestone", 0), have = held.getOrDefault("furnace", 0) + empty, made = 0;
        while (made < 4 && rock >= SmeltPlan.ROCK * (made + 1) && rock + sand - SmeltPlan.ROCK * (made + 1) >= fills(have + made + 1, urgent)) made++;
        // The very first one is made out of twelve stones in any case. Whoever has those would neither burn them nor dig for more.
        return made == 0 && have == 0 && rock >= SmeltPlan.ROCK + PIECES ? 1 : made;
    }

    private int runs(Recipe recipe) {
        int runs = 0;
        for (var step : all.steps()) if (step.recipe().equals(recipe)) runs += step.batches();
        return runs;
    }

    /** Where one more head saves the most. What is only promised does not count, but those who are out for it do. */
    private Load fetch(Plan part, Predicate<Load> open) {
        for (String item : Heads.order(raws(part))) {
            var stone = item.equals(STONE) ? stone() : null;
            if (item.equals(STONE) ? stone == null : !room(item, 0) || part != owed && covered(item, part.gather().get(item))) continue;
            var load = stone != null ? stone : new Load(Work.GATHER, item, load(item));
            if (open.test(load)) return load;
        }
        return null;
    }

    /** The raw material that this part lacks, with the work in it and those who are out for it. */
    private List<Heads.Raw> raws(Plan part) {
        var burnt = new HashMap<String, Integer>();
        for (var step : part.steps()) if (step.recipe().kind() == Kind.SMELT) for (var input : step.inputs()) burnt.merge(input, step.batches(), Integer::sum);
        return part.gather().entrySet().stream().map(e -> new Heads.Raw(e.getKey(), e.getValue(),
                pace.ticks(e.getKey()) + (double) HEAT * Math.min(e.getValue(), burnt.getOrDefault(e.getKey(), 0)) / e.getValue(),
                stock.at(e.getKey()).heads(), stock.most(e.getKey()), burnt.containsKey(e.getKey()))).toList();
    }

    /** For the next courses it is enough when those who are out bring as much as these take. All others go for the rest of the house. */
    private boolean covered(String item, int missing) { return stock.at(item).heads() * worth(item) >= missing; }

    /**
     * The next load out of a pit, or null when those who are out bring enough. All loads together are what the house still lacks, so
     * that the crew goes there once. A small rest comes along with the last one.
     */
    private Load stone() {
        var sent = stock.at(STONE);
        int due = owed.gather().getOrDefault(STONE, 0) - sent.pieces(), hands = Math.max(1, Math.min(rockHeads(), stock.most(STONE))) - sent.heads();
        return due <= 0 || hands <= 0 ? null : new Load(Work.GATHER, STONE, share(due, hands));
    }

    /** What each of so many hands takes of this many stones. */
    static int share(int due, int hands) {
        int load = Math.clamp(Math.ceilDiv(due, hands), STAIR, DUG);
        return due - load < HANDFUL ? due : load;
    }

    /** How many of the crew each material is worth, if all of them set out now. Those who bring something else for the site are not there. */
    private Map<String, Integer> fair() {
        if (fair == null) {
            int gone = stock.sent.entrySet().stream().filter(e -> !owed.gather().containsKey(e.getKey())).mapToInt(e -> e.getValue().heads()).sum();
            fair = Heads.share(raws(owed).stream().map(raw -> raw.with(0)).toList(), Math.max(1, crew - gone));
        }
        return fair;
    }

    /** How many of the whole crew belong at the rock, by the work that is left in the house, and no more than there are loads worth a stair. */
    int rockHeads() {
        int fair = 0, most = 0;
        for (var raw : raws(owed)) if (ToolWood.rock(raw.item())) {
            // One stone may just be laid and not confirmed yet. Nobody makes a pickaxe out of the last logs for that.
            if (raw.missing() < LEAST && raw.heads() == 0) continue;
            int load = raw.item().equals(STONE) ? STAIR : worth(raw.item());
            fair += fair().getOrDefault(raw.item(), 0);
            most += Math.min(raw.most(), Math.ceilDiv(raw.missing(), load));
        }
        // Somebody has to go for the last few, however little work that is beside all the rest.
        return Math.min(Math.max(1, fair), most);
    }

    /**
     * What each of those brings who belong to this material, so that the last loads come in together. No more than one can carry in
     * one kind, and no few left over for somebody else's trip.
     */
    private int load(String item) {
        int due = owed.gather().getOrDefault(item, 0);
        int most = most(item);
        int share = Math.clamp(Math.ceilDiv(due, Math.max(1, fair().getOrDefault(item, 0))), Math.min(most, Math.max(LEAST, worth(item))), most);
        if (timber(item)) share = Math.min(most, trees(Math.max(share, worth(item))));
        return due - share < LEAST && due <= most ? due : Math.min(due, share);
    }

    /**
     * Wood for the fire under so many pieces, when nobody on the site has any. The same way brings two trees for the house.
     * Null when the house takes none: then one tree near the site has to do.
     */
    Load kindling(int pieces) { return timber(Math.ceilDiv(SmeltPlan.boards(pieces), 4)); }

    /** One tree, for so many logs of any use. Null when nobody knows where one stands. */
    Load tree(int logs) { return wood == null ? null : new Load(Work.GATHER, wood, trees(logs)); }

    /** The first load for a wall that has no course yet is one tree. Whoever fells three keeps everybody waiting for the first boards. */
    static Load first(Load load) { return load.work() == Work.GATHER && timber(load.item()) && load.count() > TREE ? new Load(load.work(), load.item(), TREE, load.quick()) : load; }

    /** So many logs for something beside the house, along with two trees for it. Null when the house takes none. */
    Load timber(int logs) {
        int due = wood == null ? 0 : all.gather().getOrDefault(wood, 0);
        return due <= 0 ? null : new Load(Work.GATHER, wood, trees(logs + Math.min(due, worth(wood))));
    }

    static int most(String item) {
        return timber(item) ? TIMBER : item.endsWith("_ingot") ? INGOTS : PACK;
    }
}
