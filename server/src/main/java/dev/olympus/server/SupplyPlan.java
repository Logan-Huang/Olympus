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

        /** A visit to the furnaces that brings no raw pieces along. Null without a product, when the wall has stopped waiting since somebody looked. */
        static Load visit(String product) { return product == null ? null : new Load(Work.SMELT, product, 0); }
    }

    /**
     * What the crew can count on at this moment.
     * @param here in the packs on the site and in its furnaces, @param packs the same with the packs of those who are away
     * @param back in the packs of those who were called back, @param coming what somebody is out for and still gets nearer to
     * @param quick the part of it that comes straight back, @param runners how many are out for such a part
     * @param out how many are looking for an item, whether they get nearer to it or not
     * @param kilns furnaces that the site may set up beside those it has, @param empty how many of those it has stand empty
     * @param sent those of {@code out} on whom the crew still counts, @param most how many can be at an item at once, where that is limited
     * @param odd burnt stones among those in the packs that make no brick, since nobody has four of them
     * @param far what somebody has to set out for now, or the wall waits for it, see {@link Scouts#far}
     * @param places for how many more somebody knows a place of an item, see {@link RawPlaces#seats}, @param idle how many stand at the site with nothing to do
     * @param home what lies in the houses of the crew and what visitors bring from there. All of it is in {@code coming} as well
     */
    record Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
                 Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most, int odd, List<String> far,
                 Map<String, Integer> places, int idle, AtHome home) {
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most, int odd, List<String> far,
              Map<String, Integer> places, int idle) {
            this(here, packs, back, coming, quick, runners, out, kilns, empty, sent, most, odd, far, places, idle, AtHome.NONE);
        }
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most, int odd, List<String> far, AtHome home) {
            this(here, packs, back, coming, quick, runners, out, kilns, empty, sent, most, odd, far, Map.of(), 0, home);
        }
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most, int odd, List<String> far) {
            this(here, packs, back, coming, quick, runners, out, kilns, empty, sent, most, odd, far, Map.of(), 0, AtHome.NONE);
        }
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most, int odd) {
            this(here, packs, back, coming, quick, runners, out, kilns, empty, sent, most, odd, List.of());
        }
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns, int empty, Map<String, Sent> sent, Map<String, Integer> most) {
            this(here, packs, back, coming, quick, runners, out, kilns, empty, sent, most, 0);
        }
        Stock(Map<String, Integer> here, Map<String, Integer> packs, Map<String, Integer> back, Map<String, Integer> coming,
              Map<String, Integer> quick, int runners, Map<String, Integer> out, int kilns) { this(here, packs, back, coming, quick, runners, out, kilns, 0, sent(out, coming), Map.of()); }
        private static Map<String, Sent> sent(Map<String, Integer> out, Map<String, Integer> coming) {
            return out.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> new Sent(e.getValue(), coming.getOrDefault(e.getKey(), 0))));
        }
        private Sent at(String item) { return sent.getOrDefault(item, Sent.NONE); }
        private int most(String item) { return most.getOrDefault(item, Integer.MAX_VALUE); }
        private int places(String item) { return places.getOrDefault(item, 0); }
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
     * cottage of the 25th six walks for sixteen each took 18,000 ticks, and the wall waited for thirteen stones twice. At eight lodges of the
     * 25th and 26th nine walks brought 43 each. With 48 it is eight walks. With 64 for all the first stones come 200 ticks later.
     */
    private static final int STAIR = 48, DUG = 64;
    private static final String STONE = "cobblestone";
    /** What the wall lays while somebody is away for four trees: 2,500 ticks, and about three boards in ten ticks once the ground is clear. */
    static final int LASTS = 750;
    /** Logs of one tree. The way to the grove and back takes as long as three trees, so nobody goes for a single one while more is due. */
    static final int TREE = 6;
    /** Logs in a pack that are worth the way home by themselves. At a lodge of the 25th three of the first wave were called with eight for a few free
     * cells. Each of them had 1,200 ticks behind it, and the crew fetched 24 a head otherwise. */
    static final int HOME = 2 * TREE;
    /** Ticks of the way home for one block as the crow flies, and those in which the wall takes one log. Measured at four lodges of the 25th. */
    private static final int STEP = 10, LOG = 16;
    /** Ticks in the fire for one piece, with as many furnaces as an ordinary house has at work. */
    static final int HEAT = 200 / 8;

    /**
     * Stones burnt on top of what the bricks take, when they lie at the site anyway. At a lodge of the 25th the last forty blocks took
     * 2,500 ticks: ten stones were spread over the packs, one or two in each and four to a brick, the plan counted on them, and eleven
     * to seventeen furnaces stood empty beside ninety stones.
     */
    static final int SPARE = 32;

    private final Plan now, lacking, waits, soon, all, owed, next;
    /** The two before without what lies in the houses of the crew. Nobody goes to the trees for that. */
    private final Plan away, awayNext;
    /** What the fire works for now: the open cells, and the stones on top when there are bricks among those. */
    private final Map<String, Integer> bill, courses, whole, heated;
    private final int spare;
    /** Boards in all packs and on the way, a log as four of them. */
    private final int boards;
    private final Routes routes;
    private final String wood;
    /** The site wants furnaces for its own fire, and not only as blocks of the house. */
    private final boolean row;
    /** One wall that the stone cutter makes out of one block instead of six at the bench. */
    private final boolean cutWall;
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
        this(now, soon, all, stock, crew, routes, wood, new GatherPace(), false);
    }

    /** @param pace ticks that this crew needs for one piece */
    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes, String wood, GatherPace pace) {
        this(now, soon, all, stock, crew, routes, wood, pace, false);
    }

    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes,
               String wood, boolean cutterHere) {
        this(now, soon, all, stock, crew, routes, wood, new GatherPace(), cutterHere);
    }

    /** @param cutterHere whether a stone cutter is at hand */
    SupplyPlan(Map<String, Integer> now, Map<String, Integer> soon, Map<String, Integer> all, Stock stock, int crew, Routes routes,
               String wood, GatherPace pace, boolean cutterHere) {
        this.pace = pace;
        this.crew = Math.max(1, crew);
        this.stock = stock;
        this.routes = routes;
        this.wood = wood;
        bill = now;
        courses = soon;
        // Keep actual layable items in bill. Only price the missing input, through the grid and furnace.
        cutWall = cutterHere && Stonecutting.oneWall(all, routes) && stock.packs.getOrDefault(Stonecutting.WALL, 0) == 0
                && stock.coming.getOrDefault(Stonecutting.WALL, 0) == 0 && stock.here.getOrDefault(Stonecutting.WALL, 0) == 0;
        if (cutWall) {
            now = Stonecutting.cutBill(now);
            soon = Stonecutting.cutBill(soon);
            all = Stonecutting.cutBill(all);
        }
        waits = plan(now, stock.packs);
        var counted = sum(stock.packs, stock.coming);
        boards = counted.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum();
        // The fire takes longest, so its furnaces are part of the bill: one for each coal of pieces that nobody has burnt yet.
        int kilns = Math.min(stock.kilns, Math.ceilDiv(burns(plan(all, counted)), SmeltPlan.LEAST));
        row = kilns > 0;
        if (row) {
            all = sum(all, Map.of("furnace", kilns));
            soon = sum(soon, Map.of("furnace", kilns));
        }
        whole = all;
        var paid = plan(all, stock.packs);
        spare = spare(bricks(all, counted), paid);
        var extra = Map.of("stone", spare);
        heated = spare > 0 && bricks(now, Map.of()) > 0 ? sum(now, extra) : now;
        this.now = plan(heated, sum(stock.here, stock.back));
        lacking = plan(heated, sum(stock.packs, stock.quick));
        boolean same = soon.equals(all);
        if (spare > 0) {
            all = sum(all, extra);
            soon = same ? all : sum(soon, extra);
        }
        // While the house is low it is owed a log more for each of the crew, a load at the most. At seven of fourteen lodges of the 25th and 26th the
        // roof waited for its last logs, up to a thousand ticks. The trees near by are cut by then: at one of them three trips of 1,400 to 2,400
        // ticks brought four, five and none.
        String logs = paid.gather().entrySet().stream().filter(e -> timber(e.getKey())).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        if (logs != null && large() && crew >= TREE) {
            all = sum(all, Map.of(logs, Math.min(4 * TREE, crew / TREE * TREE)));
            if (same) soon = all;
        }
        this.all = plan(all, counted);
        this.soon = same ? this.all : plan(soon, counted);
        owed = all == whole ? paid : plan(all, stock.packs);
        next = same ? owed : plan(soon, stock.packs);
        var home = stock.home;
        var covered = home.none() ? stock.packs : sum(stock.packs, home.covers());
        away = home.none() ? owed : plan(all, covered);
        awayNext = home.none() ? next : same ? away : plan(soon, covered);
    }

    /** Pieces of a raw material that no pack has, wherever they come from. */
    int wants(String item) { return owed.gather().getOrDefault(item, 0); }

    /** Those of them that lie in no house of the crew either. */
    private int outside(String item) { return away.gather().getOrDefault(item, 0); }

    /**
     * Smelted stones that these blocks take, without the blocks that are made already. At four lodges of the 26th 216 bricks lay in the storehouse, and the walls took
     * 211 at most. The crew burnt up to 46 stones on top all the same, with 30 ways to the furnaces and 27 rounds there at one of them.
     */
    private static int bricks(Map<String, Integer> bill, Map<String, Integer> made) {
        return bill.entrySet().stream().filter(e -> SmeltPlan.product(e.getKey()) instanceof SmeltPlan.Product product && product.id().equals("stone"))
                .mapToInt(e -> SmeltPlan.product(e.getKey()).pieces(e.getValue() - made.getOrDefault(e.getKey(), 0))).sum();
    }

    /**
     * Stones to burn on top: out of those at the site that nothing of the house takes, with wood that nothing of it takes either. For the odd ones in the
     * packs others burn whatever the wood is for, since the bill has those bricks on it and nobody can make them. At two lodges of the 26th the upper floor
     * still took 25 logs, the last eight stones lay in a pack for 1,800 ticks, and the wall stood with 22 empty furnaces and 60 stones beside it.
     * @param open smelted stones that the house still takes for blocks that nobody has, @param paid its bill out of the packs */
    private int spare(int open, Plan paid) {
        int rock = Math.min(stock.here.getOrDefault(STONE, 0), paid.left().getOrDefault(STONE, 0));
        if (open == 0 || rock < PIECES) return 0;
        int boards = paid.left().entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum();
        int pieces = Math.min(Math.min(SPARE, 2 * open), rock);
        while (pieces >= PIECES && SmeltPlan.boards(pieces) > boards) pieces -= PIECES;
        return Math.max(pieces, Math.min(Math.min(whole(stock.odd), open), rock)) / PIECES * PIECES;
    }

    private static int whole(int stones) { return Math.ceilDiv(stones, PIECES) * PIECES; }

    /** Stones that the fire gets on top of what the bricks take, or 0. */
    int spare() { return spare; }

    private Plan plan(Map<String, Integer> bill, Map<String, Integer> stock) {
        return SchematicMaterials.plan(bill, stock, routes, wood);
    }

    private static Map<String, Integer> sum(Map<String, Integer> one, Map<String, Integer> other) {
        var both = new HashMap<>(one);
        other.forEach((item, count) -> both.merge(item, count, Integer::sum));
        return both;
    }

    /**
     * Whether this one leaves an item alone for now. That others are out for logs closes one cell, and no errand: whether they bring enough for the house
     * the plan has counted already. At a lodge of the 25th everybody came by such cells again and again, and for a thousand ticks nobody left for 44 logs.
     * @param shun until when the item is left alone, @param out the same, when it is only because others are out for it
     */
    static boolean shut(Load next, int shun, int out, int now) { return shun > now && !(next.work() == Work.GATHER && out == shun); }

    /** Whether the house still takes more of this raw material than the crew has in its packs. */
    boolean owed(String raw) { return owed.gather().containsKey(raw); }

    /** Pieces that only a pickaxe gets out of the ground and that nobody has in the pack yet. */
    int rock() { return owed.gather().entrySet().stream().filter(e -> ToolWood.rock(e.getKey())).mapToInt(Map.Entry::getValue).sum(); }

    /**
     * What is still made or gathered for the house, beside what is in the packs, when these lie ready in a house of the crew. Of what is gathered the whole
     * need counts, since a log is a block of the house and four boards of it. And what the plan takes of these beyond the packs: with 200 burned stones in the
     * store for 202 bricks only the four that were missing there counted, and nobody brought the others. One plan.
     */
    Map<String, Integer> parts(Map<String, Integer> ready) {
        var made = new HashMap<>(ready);
        made.keySet().removeAll(owed.gather().keySet());
        var plan = plan(whole, sum(stock.packs, made));
        var parts = HouseStock.parts(plan);
        for (var item : made.keySet()) {
            int used = plan.fromStock().getOrDefault(item, 0);
            for (var step : plan.steps()) used += step.batches() * java.util.Collections.frequency(step.inputs(), item);
            used -= stock.packs.getOrDefault(item, 0);
            if (used > parts.getOrDefault(item, 0)) parts.put(item, used);
        }
        return parts;
    }

    /** What the packs lack for these blocks, and what that is made from. @param coming what somebody brings beside them. One plan. */
    java.util.Set<String> lacks(Map<String, Integer> next, Map<String, Integer> coming) {
        var made = plan(next, sum(stock.packs, coming));
        var lacks = new java.util.HashSet<>(made.gather().keySet());
        // What nobody can make or gather, too.
        lacks.addAll(made.missing().keySet());
        lacks.addAll(made.shut().keySet());
        // A board helps as well as the log for it. Boards out of logs that somebody has are no reason to go.
        for (boolean more = true; more; ) {
            more = false;
            for (var step : made.steps()) if (step.inputs().stream().anyMatch(lacks::contains)) more |= lacks.add(step.recipe().output());
        }
        return lacks;
    }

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

    /**
     * Whether the free cells lack a tree or more of this wood, whatever else there is to lay. Two lodges of the 25th had a hundred free cells for boards
     * and none at the site for a thousand ticks, with 150 logs in the packs of those who filled them up. Whoever is on the way home counts. One plan.
     */
    boolean dry(String raw) { return timber(raw) && plan(bill, sum(stock.here, stock.back)).gather().getOrDefault(raw, 0) >= TREE; }

    /**
     * Whether this wood lies at the site for less time than somebody needs from so far away, while the next courses take a tree more than there is. At a
     * lodge of the 25th 60 logs were laid in 600 ticks, and those who had 90 in their packs were called when the site had none.
     * @param away blocks to the site. One plan
     */
    boolean thin(String raw, int away) {
        var near = sum(stock.here, stock.back);
        return timber(raw) && near.getOrDefault(raw, 0) * LOG < away * STEP && plan(courses, near).gather().getOrDefault(raw, 0) >= TREE;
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

    /** What has to come out of the fire for the blocks that could be laid now. For bricks that somebody brings from a store the wall waits as well, but not for the fire. One plan.
     * @param fire pieces in the furnaces, as for {@link #shortage} */
    Map<String, Integer> hurry(Map<String, Integer> fire) {
        var open = fired(plan(heated, without(fire)));
        var due = rest();
        open.keySet().removeIf(product -> !due.containsKey(product) && fire.getOrDefault(product, 0) <= 0);
        return open;
    }

    /** What the whole house still puts into the fire, beside what lies in there. */
    Map<String, Integer> rest() { return fired(all); }

    private static Map<String, Integer> fired(Plan part) {
        return part.steps().stream().filter(step -> step.recipe().kind() == Kind.SMELT)
                .collect(Collectors.toMap(step -> step.recipe().output(), step -> step.batches() * step.recipe().count(), Integer::sum));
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
        return plan(whole, without(taken)).gather().equals(fetched());
    }

    /** What still has to be fetched for the whole house. One plan, the first time. */
    private Map<String, Integer> fetched() {
        if (fetched == null) fetched = plan(whole, stock.here).gather();
        return fetched;
    }

    /** Whether the crew has not enough of this raw material yet for all of the house, whether it has to burn first or not. */
    boolean lacksInAll(String raw) { return fetched().getOrDefault(raw, 0) > 0; }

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

    /** How many blocks of the house this pack pays for, whether their turn has come or not. A way to the trees outlasts the next courses. */
    int ahead(Map<String, Integer> held) {
        return whole.entrySet().stream().mapToInt(e -> Math.min(e.getValue(), held.getOrDefault(e.getKey(), 0))).sum();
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

    /** Boards in the packs at the site beyond what the next courses take, a log as four of them. One plan.
     * @param urgent the wall waits for the fire. Then only what can be laid at once keeps its boards */
    int firewood(boolean urgent) {
        int here = stock.here.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum();
        return here - plan(urgent ? bill : courses, Map.of()).gather().entrySet().stream().filter(e -> timber(e.getKey())).mapToInt(e -> 4 * e.getValue()).sum();
    }

    /**
     * Whether this fire gives way to another one: the blocks of it that could be laid now are at hand or burn already, and for others that
     * wait raw material lies at the site for all the free furnaces, or takes all the wood there is. At a lodge of the 25th eleven of fifteen
     * furnaces burnt panes for later while sixty-five cells waited for bricks. At the next one eight loads of panes took the last fifty
     * boards, and 126 stones lay beside empty furnaces. Goes through the steps of one plan.
     * @param free furnaces that take a load now, @param cold pieces that lie in the others and still wait for wood
     */
    boolean yields(String product, int free, int cold) {
        int lying = 0;
        for (var step : now.steps()) {
            if (step.recipe().kind() != Kind.SMELT) continue;
            if (step.recipe().output().equals(product)) return false;
            lying += Math.min(step.batches(), step.inputs().stream().mapToInt(raw -> stock.here.getOrDefault(raw, 0)).sum());
        }
        int wood = stock.here.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum();
        return lying >= PIECES && free * SmeltPlan.LEAST <= lying || lying + cold >= PIECES && wood <= SmeltPlan.boards(lying + cold);
    }

    /**
     * What this pack holds too little of for one turn at the bench, out of a recipe of this one material that the house still needs, and
     * how many the turn takes. The same for raw stones, which go into the fire by fours. Null when there is none. Goes through the steps of
     * the plan twice.
     */
    Map.Entry<String, Integer> rest(Map<String, Integer> held) {
        for (var step : all.steps()) {
            if (step.recipe().kind() != Kind.CRAFT) continue;
            var slots = step.recipe().slots().stream().filter(slot -> !slot.isEmpty()).toList();
            for (String item : slots.getFirst()) if (held.getOrDefault(item, 0) > 0 && held.get(item) < slots.size() && slots.stream().allMatch(slot -> slot.contains(item)))
                return Map.entry(item, slots.size());
        }
        for (var step : all.steps()) if (step.recipe().kind() == Kind.SMELT && SmeltPlan.whole(step.recipe().output()))
            for (String raw : step.inputs()) if (held.getOrDefault(raw, 0) > 0 && held.get(raw) < PIECES) return Map.entry(raw, PIECES);
        return null;
    }

    /** What to ask a mate for, or nothing when the own pack pays for one turn at the bench, and how many pieces are to be made. */
    record Parts(String item, int count, int pieces) {}

    /** Pieces that the house still takes, that nobody has yet and that are made at a bench, and what is mixed for others on the way, in the order of the plan. */
    List<String> benched() {
        return all.steps().stream().filter(step -> !step.recipe().output().equals("furnace")
                        && (step.recipe().table() && whole.containsKey(step.recipe().output()) || mixes(step)))
                .map(step -> step.recipe().output()).distinct().toList();
    }

    /** Two or more things go into it that come from different trips, as earth and gravel, a dye and wool or a torch and iron. */
    private boolean mixes(SchematicMaterials.Step step) {
        return step.recipe().kind() == Kind.CRAFT && step.inputs().stream().filter(input -> !input.isEmpty()).distinct().count() > 1 && mixed(step.recipe().output());
    }

    /** By the item, see {@link #mixed}. */
    private final Map<String, Boolean> mixed = new HashMap<>();

    /** Whether it takes more than one kind of raw material. All wood is one, since a stick may come from any. One small plan for each item. */
    boolean mixed(String item) {
        return mixed.computeIfAbsent(item, key -> plan(Map.of(key, 1), Map.of()).gather().keySet().stream().map(raw -> timber(raw) ? "wood" : raw).distinct().count() > 1);
    }

    /** A cell for it is open now, or one for what is made of it. */
    boolean open(String item) { return whole.containsKey(item) ? bill.getOrDefault(item, 0) > 0 : made(lacking, item) > 0; }

    /** One of the next courses takes it. */
    boolean soon(String item) { return courses.getOrDefault(item, 0) > 0; }

    /** How many of these nobody has. */
    int missing(String item) { return whole.containsKey(item) ? Math.max(0, whole.get(item) - stock.packs.getOrDefault(item, 0)) : made(all, item); }

    private static int made(Plan part, String item) {
        return part.steps().stream().filter(step -> step.recipe().output().equals(item)).mapToInt(step -> step.batches() * step.recipe().count()).sum();
    }

    /**
     * What somebody without the material asks a mate at the site for, to make these pieces at the bench. All of them, or half, or one turn. Null when it has to
     * burn first, when it takes two kinds out of other packs, or when a block that is open now would lack it. At a house of the 26th
     * twenty-five people claimed the last three doors one after the other and let go of them, with fifty boards beside them. The doors came 900 ticks later.
     * One plan for the house, and small ones for the pieces alone: eight, and three for each kind that may go into it.
     * @param soon nobody can lay it yet, so the next courses come first
     */
    Parts parts(String item, int due, Map<String, Integer> held, boolean soon) {
        var kinds = new java.util.LinkedHashSet<String>();
        var steps = plan(Map.of(item, 1), Map.of()).steps();
        if (mixed(item)) return goods(item, due, soon) instanceof Goods goods ? goods.lacks(held) : null;
        // Furnaces have an order of their own, see StonePool.
        if (due < 1 || item.equals("furnace") || steps.isEmpty() || !steps.getLast().recipe().table() || steps.stream().anyMatch(step -> step.recipe().kind() != Kind.CRAFT)) return null;
        for (int i = steps.size() - 1; i >= 0; i--) for (var slot : steps.get(i).recipe().slots()) kinds.addAll(slot);
        kinds.removeIf(kind -> stock.here.getOrDefault(kind, 0) <= held.getOrDefault(kind, 0));
        var bare = new HashMap<>(held);
        bare.remove(item);
        var alone = plan(Map.of(item, 1), bare);
        boolean pays = paid(alone);
        if (kinds.isEmpty() && !pays) return null;
        // What the other cells leave over has to pay for the pieces.
        var rest = new HashMap<>(soon ? courses : bill);
        rest.remove(item);
        var over = new HashMap<>(plan(rest, stock.here).left());
        over.remove(item);
        for (int pieces : lots(due, steps.getLast().recipe().count())) {
            if (!paid(plan(Map.of(item, pieces), over))) continue;
            if (pays) return new Parts("", 0, pieces);
            for (String kind : kinds) {
                var pack = new HashMap<>(bare);
                int mine = pack.getOrDefault(kind, 0);
                pack.put(kind, stock.here.get(kind));
                var made = plan(Map.of(item, pieces), pack);
                int takes = pack.get(kind) - made.left().getOrDefault(kind, 0) - mine;
                if (paid(made)) return new Parts(kind, takes, pieces);
            }
        }
        return null;
    }

    /** What goes into so many pieces out of several raw goods, which come home in as many packs. */
    record Goods(Map<String, Integer> kinds, int pieces) {
        /** So much of that lies in one pack. */
        int in(Map<String, Integer> held) { return kinds.entrySet().stream().mapToInt(e -> Math.min(e.getValue(), held.getOrDefault(e.getKey(), 0))).sum(); }

        /** The kind that this pack lacks most of. With that its owner asks for the next one, so that all of them meet in one pack. */
        Parts lacks(Map<String, Integer> held) {
            var most = kinds.keySet().stream().sorted().max(Comparator.comparingInt(kind -> lacks(kind, held))).filter(kind -> lacks(kind, held) > 0);
            return most.map(kind -> new Parts(kind, lacks(kind, held), pieces)).orElse(new Parts("", 0, pieces));
        }

        private int lacks(String kind, Map<String, Integer> held) { return kinds.get(kind) - held.getOrDefault(kind, 0); }
    }

    /**
     * What has to meet in one pack for a piece out of several raw goods, or null when it takes one kind, or when the packs at the site do not pay for it. All
     * pieces, or by halves as many as they pay for, since each gift takes two away from the wall. Ahead of the wall no less than half. What has to burn has burnt already.
     * With each raw material in a pack of its own nobody made 48 kinds of our thirteen drawings: lanterns, mud bricks, coarse dirt, carpets, stained glass.
     * At most nine plans.
     */
    Goods goods(String item, int due, boolean soon) {
        var steps = plan(Map.of(item, 1), Map.of()).steps();
        if (due < 1 || steps.isEmpty() || steps.getLast().recipe().kind() != Kind.CRAFT || !mixed(item)) return null;
        // What is laid as it is or takes one kind keeps its share. Two pieces of this sort would only wait for each other.
        var rest = new HashMap<>(soon ? courses : bill);
        rest.keySet().removeIf(this::mixed);
        var over = new HashMap<>(plan(rest, stock.here).left());
        over.remove(item);
        int turn = Math.min(due, steps.getLast().recipe().count());
        for (int pieces = due; ; pieces = Math.max(turn, pieces / 2)) {
            var made = plan(Map.of(item, pieces), over);
            if (paid(made) && made.steps().stream().allMatch(step -> step.recipe().kind() == Kind.CRAFT)) {
                var kinds = new HashMap<String, Integer>();
                over.forEach((kind, count) -> { if (count > made.left().getOrDefault(kind, 0)) kinds.put(kind, count - made.left().getOrDefault(kind, 0)); });
                return new Goods(kinds, pieces);
            }
            if (pieces == turn || soon && pieces < due) return null;
        }
    }

    /** So many of these, up to what is due, this pack alone pays for at the bench. Whole turns, and nothing that has to burn first. At most six small plans. */
    int pays(String item, int due, Map<String, Integer> held) {
        var steps = plan(Map.of(item, 1), Map.of()).steps();
        if (due < 1 || steps.isEmpty() || !steps.getLast().recipe().table() || steps.stream().anyMatch(step -> step.recipe().kind() != Kind.CRAFT)) return 0;
        var bare = new HashMap<>(held);
        bare.remove(item);
        if (paid(plan(Map.of(item, due), bare))) return due;
        int turn = steps.getLast().recipe().count(), least = 0, most = Math.min(16, Math.ceilDiv(due, turn) - 1);
        while (least < most) {
            int turns = (least + most + 1) / 2;
            if (paid(plan(Map.of(item, turns * turn), bare))) least = turns;
            else most = turns - 1;
        }
        return least * turn;
    }

    /** How many somebody takes on whose own pack is asked for no more: what it pays for, one turn at least. What takes no bench is counted by {@link #parts} already. */
    int own(String item, int pieces, Map<String, Integer> held) {
        var steps = plan(Map.of(item, 1), Map.of()).steps();
        return !steps.isEmpty() && !steps.getLast().recipe().table() ? pieces : Math.max(1, pays(item, pieces, held));
    }

    /** Whether the packs at the site have enough for these besides what the wall takes first. One plan for the house and a small one. @param later no cell for it is free yet */
    boolean spares(String item, int pieces, boolean later) {
        var rest = new HashMap<>(later ? courses : bill);
        rest.remove(item);
        var over = new HashMap<>(plan(rest, stock.here).left());
        over.remove(item);
        return paid(plan(Map.of(item, pieces), over));
    }

    /** Nothing has to be fetched for it. */
    private static boolean paid(Plan plan) { return plan.gather().isEmpty() && plan.missing().isEmpty() && plan.shut().isEmpty(); }

    /** All of them, or half, or one turn at the bench. */
    private static int[] lots(int due, int turn) { return due <= turn ? new int[]{due} : due <= 2 * turn ? new int[]{due, turn} : new int[]{due, due / 2, turn}; }

    /**
     * The next step toward these pieces out of this pack alone, or null: the boards out of the logs, then slabs, then the piece. At a house of the 26th somebody
     * with logs for a barrel took its cell and let go of it ten times, because the bench takes no logs. Four small plans at the most.
     */
    Load step(String item, int due, Map<String, Integer> held) {
        var bare = new HashMap<>(held);
        bare.remove(item);
        var whole = plan(Map.of(item, 1), Map.of()).steps();
        if (due < 1 || whole.isEmpty()) return null;
        for (int pieces : lots(due, whole.getLast().recipe().count())) {
            var made = plan(Map.of(item, pieces), bare);
            if (made.steps().isEmpty() || !paid(made)) continue;
            var first = made.steps().getFirst();
            return first.recipe().kind() == Kind.CRAFT ? new Load(Work.CRAFT, first.recipe().output(), first.batches() * first.recipe().count()) : null;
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
        if (load == null) load = early(open);
        if (load == null && stock.runners < hands()) load = handful(gather);
        if (load == null) load = make(soon, held, open, false);
        if (load == null) load = make(all, held, open, true);
        if (load == null) load = fetch(next, gather);
        if (load == null) load = make(all, held, open, false);
        if (load == null) load = fetch(owed, gather);
        if (load == null) load = again(gather);
        return load == null ? everybody(held, open) : load;
    }

    /** What this pack can do for the fire: something burns, or a furnace is made for it. */
    Load fire(Map<String, Integer> held, Predicate<Load> open) {
        return next(held, open.and(load -> load.work() == Work.SMELT || load.item().equals("furnace")));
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

    /**
     * One sets out in time for each kind that lies far away. The others follow when it is worth the most, see {@link Heads}. For a bed that is more than
     * one load as many go as there are loads and known places, up to a fifth of the crew or two: at an order on the second seed the sand for 74 panes lay in a
     * dozen places, the first one left after 2,700 ticks, and the house waited 5,000 for the last of it.
     */
    private Load early(Predicate<Load> open) {
        for (String item : stock.far) {
            int out = stock.out.getOrDefault(item, 0);
            if (!all.gather().containsKey(item) || out > 0 && (!FieldMaterials.BANK.contains(item) || out >= Math.max(2, crew / 5) || stock.places(item) <= 0 || !room(item, 0))) continue;
            var load = new Load(Work.GATHER, item, load(item));
            if (open.test(load)) return load;
        }
        return null;
    }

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
            int left = outside(e.getKey());
            if (e.getKey().equals(STONE)) {
                var stone = stone();
                if (stone != null && gather.apply(stone) != null) return stone;
                continue;
            }
            if (!room(e.getKey(), 0)) continue;
            int count = Math.clamp(Math.max(Math.ceilDiv(e.getValue(), hands()), Math.ceilDiv(left, loads(e.getKey(), worth(e.getKey())))), FEW, HANDFUL);
            // Most of a short trip is the way. As long as the house takes far more of it nobody walks for less than this.
            int worth = worth(e.getKey());
            if (all.gather().getOrDefault(e.getKey(), 0) >= 2 * worth) count = Math.max(count, worth);
            var load = gather.apply(new Load(Work.GATHER, e.getKey(), count, true));
            if (load != null) return load;
        }
        return null;
    }

    /** Whether somebody has to go to the trees for this house anyway. */
    boolean timberDue() { return owed.gather().keySet().stream().anyMatch(SupplyPlan::timber); }

    static boolean timber(String item) { return item.endsWith("_log") || item.endsWith("_stem"); }
    private static int trees(int logs) { return Math.ceilDiv(logs, TREE) * TREE; }

    /** Loads of an item that the house still takes, whoever is out for them. */
    private int loads(String item, int each) { return Math.max(1, Math.ceilDiv(outside(item), Math.max(LEAST, each))); }

    /**
     * No more runners for one thing than it takes loads. Six logs for the last slabs are one trip, and whoever is free
     * takes the next thing on the bill. At the cottage of the 24th four looked for the same six logs and nobody dug a stone.
     */
    private boolean room(String item, int more) {
        // A visitor brings it.
        if (away != owed && outside(item) == 0) return false;
        int out = stock.out.getOrDefault(item, 0);
        // Of the last wood somebody goes for all that nobody brings, however many are on their way home with the loads before.
        if (more == 0 && ends(item)) {
            var sent = stock.at(item);
            return all.gather().containsKey(item) && out - (sent.pieces() > 0 ? sent.heads() : 0) < Math.ceilDiv(all.gather().get(item), HOME);
        }
        // For wood only those who still count, and for the rest as long as somebody knows a place for one more. At a lodge of the 26th three were due and
        // three out, one of them lost, and nobody left for 1,200 ticks.
        int heads = timber(item) || stock.places(item) > 0 ? stock.at(item).heads() : out;
        // A scout for sand is one of the few until it is home again. Counted out after a while, as others are, it had seven behind it.
        return heads < loads(item, whole(item)) + more && (!FieldMaterials.BANK.contains(item) || out < stock.most(item) || stock.places(item) > 0);
    }

    /** Rock and sand come out fast once somebody stands there, and the second tree stands beside the first. */
    private static int worth(String item) {
        return item.equals("cobblestone") || item.equals("cobbled_deepslate") || FieldMaterials.source(item) ? HANDFUL : timber(item) ? 2 * TREE : FEW;
    }

    /**
     * What somebody brings who goes for a whole load. At two lodges of the 25th thirty walks for twelve logs each took 49,000 ticks, half of them the way
     * out, the search and the way home. Four trees cost one way, as long as the house still takes two such loads. The first ones to leave bring two trees
     * all the same: at another lodge eleven left for four each, and the site had no board for 1,500 ticks. When the site of a large house runs out of
     * wood three are called home with two trees, so with three out all others fill up. At another one twelve left for two each.
     */
    private int whole(String item) {
        return timber(item) && !ends(item) && (boards >= LASTS || large() && stock.at(item).heads() >= CALLED) ? 4 * TREE : worth(item);
    }

    /**
     * Whether the house takes no more than this wood, with what those who are out still cut. The roof waits for the last piece of it, so it comes in
     * small loads that are home at the same time. At twin lodges of the 26th one had it in time. At the other two were sent for sixteen each, came
     * back after 2,700 and 3,300 ticks, and the last forty blocks took a thousand ticks longer.
     */
    private boolean ends(String item) { return timber(item) && outside(item) < LAST; }

    /** Logs of the last wave, those out for wood who can be called home at the same time, and blocks for each of the crew that take longer than a
     * trip for four trees, which is some 2,300 ticks. */
    private static final int LAST = 8 * TREE, CALLED = 3, LONG = 20;

    private boolean large() { return whole.values().stream().mapToInt(count -> count).sum() >= LONG * crew; }

    /**
     * Nothing else to do, and the wall waits for something that nobody has in the pack yet. Whoever is out for it may be
     * looking in the wrong direction, so one more goes, too. Never more than twice what is due. Nobody has to look for stone: a pit
     * leads to it anywhere, and whoever does not get there counts no more after a while.
     */
    private Load again(UnaryOperator<Load> gather) {
        for (var e : waits.gather().entrySet()) {
            // One fresh clay promise covers the cut. A stalled errand falls out of coming as usual.
            if (cutWall && e.getKey().equals("clay_ball") && !all.gather().containsKey("clay_ball")) continue;
            if (e.getKey().equals(STONE) || stock.coming.getOrDefault(e.getKey(), 0) >= 2 * e.getValue() || !room(e.getKey(), 1)) continue;
            int count = Math.min(HANDFUL, Math.max(FEW, Math.min(e.getValue(), worth(e.getKey()))));
            var load = gather.apply(new Load(Work.GATHER, e.getKey(), count, true));
            if (load != null) return load;
        }
        return null;
    }

    /**
     * A third of the crew stands there with nothing to do, and the wall waits for something that nobody has in the pack. Then everybody goes for it, each to
     * another place, however many are out already. Whoever comes home with enough calls the others back. Only somebody who has nothing for an open cell. At
     * two orders of the 26th the wall stood for 1,800 and for 5,000 ticks with fifteen beside it and one to three out for the last eight logs and 34 grains of sand.
     */
    private Load everybody(Map<String, Integer> held, Predicate<Load> open) {
        if (stock.idle < hands() || layable(held) > 0) return null;
        for (var e : waits.gather().entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry::getKey)).toList()) {
            // What lies in a house of the crew only has to be carried over.
            if (e.getKey().equals(STONE) || stock.places(e.getKey()) <= 0 || outside(e.getKey()) == 0) continue;
            var load = new Load(Work.GATHER, e.getKey(), Math.clamp(e.getValue(), FEW, HANDFUL), true);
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
            if (kiln) runs = Math.min(runs, own(held));
            int count = Math.min(STACK, runs * recipe.count());
            // One loader for each coal of pieces. The last odd stone does not send seven to the furnaces.
            if (recipe.kind() == Kind.SMELT && stock.out.getOrDefault(recipe.output(), 0) >= Math.max(1, Math.ceilDiv(due, SmeltPlan.LEAST))) continue;
            // Four stones are one craft of bricks, and with nothing in the fire they are worth it.
            boolean waited = recipe.kind() == Kind.SMELT && lacking.steps().stream().anyMatch(step -> step.recipe().equals(recipe));
            // Bricks out of the fire take no bench. Somebody stood 900 ticks with six stones for the last twelve bricks, since four were no batch.
            boolean quick = recipe.kind() == Kind.CRAFT && SmeltPlan.product(recipe.output()) != null && due * recipe.count() <= HANDFUL
                    && recipe.slots().stream().filter(slot -> !slot.isEmpty()).count() <= 4;
            // Once all the clay is on site, two half loads in separate packs must not wait for another dig.
            boolean splitClay = recipe.kind() == Kind.SMELT && recipe.output().equals("brick")
                    && stock.here.getOrDefault("clay_ball", 0) >= due && !owed("clay_ball");
            if (runs < 1 || !kiln && !quick && !splitClay && quote == null && count < Math.min(waited ? PIECES : LEAST, due * recipe.count())) continue;
            var load = new Load(recipe.kind() == Kind.SMELT ? Work.SMELT : Work.CRAFT, recipe.output(), count, false, quote);
            if (open.test(load)) return load;
        }
        return null;
    }

    /** Furnaces that this pack pays for and fills by itself. Whoever can make one does not wait for that of a mate. */
    int own(Map<String, Integer> held) {
        int sand = held.entrySet().stream().filter(e -> !e.getKey().equals(STONE)).mapToInt(e -> Math.min(e.getValue(), burnt(e.getKey()))).sum();
        boolean urgent = lacking.steps().stream().anyMatch(step -> step.recipe().kind() == Kind.SMELT);
        // While the wall waits the stones of the others go into it, too. In a scene of the 25th 70 stones of the plot lay in seven packs, each of
        // them too small for a furnace and its load, and all seven went down the pit with theirs.
        int mates = urgent && burnt(STONE) > 0 ? Math.max(0, stock.here.getOrDefault(STONE, 0) - held.getOrDefault(STONE, 0)) : 0;
        int empty = stock.empty + (mates == 0 ? 0 : stock.out.getOrDefault("furnace", 0) + Math.max(0, stock.here.getOrDefault("furnace", 0) - held.getOrDefault("furnace", 0)));
        int made = row ? kilns(held, sand + mates, empty, urgent) : 0;
        // At a lodge of the 25th the first seventeen stones became two furnaces for sand, and the wall waited for bricks. Some of them have to burn.
        if (burnt(STONE) > 0) made = Math.min(made, Math.max(empty + held.getOrDefault("furnace", 0) == 0 ? 1 : 0, (held.getOrDefault(STONE, 0) + mates - PIECES) / SmeltPlan.ROCK));
        return made;
    }

    /** Stones in the packs at the site. */
    int stones() { return stock.here.getOrDefault(STONE, 0); }

    /** Furnaces for which four stones each are enough. Nothing burns in the first of them otherwise. */
    private static final int FIRST = 4;
    /** One craft of bricks. */
    static final int PIECES = 4;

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
    private Load fetch(Plan part, UnaryOperator<Load> gather) {
        for (String item : Heads.order(raws(part))) {
            var stone = item.equals(STONE) ? stone() : null;
            if (item.equals(STONE) ? stone == null : !room(item, 0) || part != owed && covered(item, awayNext.gather().getOrDefault(item, 0))) continue;
            var load = gather.apply(stone != null ? stone : new Load(Work.GATHER, item, load(item)));
            if (load != null) return load;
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
    private boolean covered(String item, int missing) { return stock.at(item).heads() * whole(item) >= missing; }

    /**
     * The next load out of a pit, or null when those who are out bring enough. All loads together are what the house still lacks, so
     * that the crew goes there once. A small rest comes along with the last one. What lies in a house of the crew is dug already, and a stack of it is one walk.
     */
    private Load stone() {
        var sent = stock.at(STONE);
        int due = outside(STONE) - sent.pieces(), hands = Math.max(1, Math.min(rockHeads(), stock.most(STONE))) - sent.heads();
        return due <= 0 || hands <= 0 ? null : new Load(Work.GATHER, STONE, share(due, hands));
    }

    /**
     * Whether nobody goes for the stones of a single cell, because the packs, the furnaces and those who are out have all that the house takes, or
     * there is no place for one more at the rock. At a lodge of the 25th six went for such a cell past the plan and brought 288 stones, and 236 were left
     * over in the end. Somebody goes all the same when stones lie here and nobody does anything with them.
     * @param idle ticks since anybody was at a furnace of the site
     */
    boolean quarried(int idle) { return stone() == null && (idle <= PATIENCE || stock.here.getOrDefault(STONE, 0) == 0); }

    /**
     * How many stones somebody brings who goes for a single cell: as many as the plan would send them for. A whole pack for seven stones is what was
     * left over at the lodge. Where the plan sends nobody it is what the cell takes, and a handful at least for the walk.
     */
    int fetch(int due) {
        var load = stone();
        return load == null ? Math.clamp(due, HANDFUL, DUG) : load.count();
    }

    /** For the log: what the bill still takes of stone, what pays for it, and who is out for the rest. */
    String stoneBill() {
        var sent = stock.at(STONE);
        return "due=" + owed.gather().getOrDefault(STONE, 0) + " outside=" + outside(STONE) + " burns=" + burnt(STONE) + " kilns=" + stock.kilns + " packs=" + stock.packs.getOrDefault(STONE, 0) + "/" + stock.packs.getOrDefault("stone", 0)
                + "/" + stock.packs.getOrDefault("furnace", 0) + " coming=" + stock.coming.getOrDefault(STONE, 0) + " sent=" + sent.pieces() + "/" + sent.heads() + " heads=" + rockHeads() + "/" + stock.most(STONE);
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

    /**
     * How many of the whole crew belong at the rock, by the work that is left in the house, and no more than there are loads worth a stair. A quarter
     * more while a stack or more has to burn: a stone that is here is half way to the wall. At four lodges of the 25th eight went, the stones came in
     * from 1,800 to 4,900, and fifty cells stood free for bricks all that time.
     */
    int rockHeads() {
        int fair = 0, most = 0;
        for (var raw : raws(owed)) if (ToolWood.rock(raw.item())) {
            int missing = Math.min(raw.missing(), outside(raw.item()));
            // One stone may just be laid and not confirmed yet. Nobody makes a pickaxe out of the last logs for that.
            if (missing < LEAST && raw.heads() == 0) continue;
            int load = raw.item().equals(STONE) ? STAIR : worth(raw.item());
            fair += fair().getOrDefault(raw.item(), 0);
            most += Math.min(raw.most(), Math.ceilDiv(missing, load));
        }
        // Somebody has to go for the last few, however little work that is beside all the rest.
        return Math.min(Math.max(1, burnt(STONE) >= DUG ? fair + Math.ceilDiv(fair, 4) : fair), most);
    }

    /**
     * What each of those brings who belong to this material, so that the last loads come in together. No more than one can carry in
     * one kind, and no few left over for somebody else's trip.
     */
    private int load(String item) {
        if (ends(item)) {
            int rest = all.gather().getOrDefault(item, outside(item));
            return Math.ceilDiv(rest, Math.ceilDiv(rest, HOME));
        }
        int due = outside(item);
        int most = most(item);
        int share = Math.clamp(Math.ceilDiv(due, Math.max(1, fair().getOrDefault(item, 0))), Math.min(most, Math.max(LEAST, whole(item))), most);
        if (timber(item)) share = Math.min(most, trees(Math.max(share, whole(item))));
        return due - share < LEAST && due <= most ? due : Math.min(due, share);
    }

    /**
     * Wood for the fire under so many pieces, when nobody on the site has any. The same way brings two trees for the house.
     * Null when the house takes none: then one tree near the site has to do.
     */
    Load kindling(int pieces) { return timber(Math.ceilDiv(SmeltPlan.boards(pieces), 4)); }

    /** One tree, for so many logs of any use. Null when nobody knows where one stands. */
    Load tree(int logs) { return wood == null ? null : new Load(Work.GATHER, wood, trees(logs)); }

    /** Logs that the house still takes and that nobody has or brings, and the kind of them. Null when it takes none. */
    Load wood() {
        int due = wood == null ? 0 : all.gather().getOrDefault(wood, 0);
        return due <= 0 ? null : new Load(Work.GATHER, wood, due);
    }

    /** Logs that each of the crew still fells on another way, when nobody has or brings them yet. An axe is for those as well. */
    int again() { return wood == null ? 0 : Math.min(4 * TREE, all.gather().getOrDefault(wood, 0) / Math.max(1, crew)); }

    /**
     * Whether the wood at the site, and of those who were called home, is worth less than one tree. At five lodges of the 25th 25 of the 48 who went to the trees for the
     * first time after 1,000 ticks brought one tree each, since the lowest courses still waited for bricks. 82 logs and 110 boards lay at one of the sites.
     */
    boolean bare() { return sum(stock.here, stock.back).entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum() < 4 * TREE; }

    /** The first load for a wall that has no course yet is one tree. Whoever fells three keeps everybody waiting for the first boards. */
    static Load first(Load load) { return load.work() == Work.GATHER && timber(load.item()) && load.count() > TREE ? new Load(load.work(), load.item(), TREE, load.quick()) : load; }

    /** So many logs for something beside the house, along with a load for it. Null when the house takes none. */
    Load timber(int logs) {
        int due = wood == null ? 0 : all.gather().getOrDefault(wood, 0);
        return due <= 0 ? null : new Load(Work.GATHER, wood, trees(logs + Math.min(due, whole(wood))));
    }

    static int most(String item) {
        return timber(item) ? TIMBER : item.endsWith("_ingot") ? INGOTS : PACK;
    }
}
