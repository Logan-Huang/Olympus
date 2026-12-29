package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * How much of one material a crew can really use, and who brings the rest. Counted from the packs each time it is asked.
 * Nothing is booked here, so nothing can go stale here. Pure, unit tested.
 *
 * <p>A block in a pack or a promise to bring one keeps the others from fetching it. That is only right as long as its
 * owner is on this site, can use it and gets on with it.
 */
final class CrewStock {
    private CrewStock() {}

    /** Ticks a holder may have open work for its stock without laying any of it. A climb to a roof and a click take 200. */
    static final int HOLD = 400;
    /** Ticks a run at a bench or furnace may go without a finished step, and as many more for each of the eight pieces a furnace burns in one. */
    static final int MAKE = 1200, BURN = 200;
    /** Ticks a trip may go without a new piece in the pack: some 500 blocks on foot. */
    static final int TRIP = 2400;
    /** Ticks without a turn at the site, as in a fight, a shelter or a hole. */
    static final int QUIET = 200;
    /** Blocks from the plot within which a pack is at hand, and within which a neighbour is worth calling. */
    static final int YARD = 16, NEAR = 64;
    /** Ticks for which nobody sets out for what the others at the site have in their packs, laid or not. */
    static final int SOON = 1200;
    /** Hand-overs of one material without a block of it laid. After that the cells are the trouble, not the hands. */
    static final int PASSES = 3;
    /** Blocks up or down that a walk manages by itself. Whoever stands higher or lower has to know the way. */
    static final int STEP = 3;
    /** Holders whose way is looked up for one request. */
    static final int WAYS = 3;
    /** Ticks for which the same two do not try the same hand-over again, after one that failed and after a look for a way. */
    static final int CLOSED = 1200, NO_WAY = 400;
    /** The same for a holder who is still outside the plot: it is at the site by then, and the ground there is known. */
    static final int COMING = 40;
    /** Earth a builder keeps for its own next column. */
    static final int COLUMN = 8;

    enum Promise {
        NONE, MAKING, TRIP;
        /** @param busy it is at it now, @param out on a trip or too far away to be at a bench of this site */
        static Promise of(boolean busy, boolean out) { return !busy ? NONE : out ? TRIP : MAKING; }
    }

    /**
     * One other member of the crew, as it is this tick.
     * @param able alive, in this world, still assigned here and not shut in
     * @param away blocks between it and the plot
     * @param quiet ticks since its last turn at the site
     * @param out on a trip, whatever for
     * @param held units in its pack that it may spend on the plan
     * @param idle ticks for which there was open work for them and it laid none
     * @param promised units it is making or bringing, the ones already in its pack included
     * @param since ticks since it last got any closer to that, over all its attempts
     */
    record Hand<T>(T who, boolean able, double away, int quiet, boolean out, int held, int idle, Promise promise, int promised, int since) {
        private boolean here() { return able && !out && away <= YARD && quiet <= QUIET; }

        /** The same one, asked for so many. */
        Hand<T> with(int pieces) { return new Hand<>(who, able, away, quiet, out, pieces, idle, promise, promised, since); }

        /** Has some here. Somebody out on a trip is not asked, whatever is in the pack. */
        boolean near() { return able && !out && away <= YARD && held > 0; }

        /** Close by, with a free moment soon and with something that it does not get laid. */
        private boolean gives(double reach) { return able && !out && quiet <= 20 && away <= reach && held > 0 && idle > HOLD; }

        /** What it will lay itself or is about to finish making. */
        int atHand() {
            if (!here()) return 0;
            int made = promise == Promise.MAKING && since <= MAKE + BURN * Math.min(promised, 8) ? promised : 0;
            return Math.max(idle <= HOLD ? held : 0, made);
        }

        /** What a trip brings. Nobody can lay it yet. */
        int coming() { return able && promise == Promise.TRIP && since <= TRIP ? Math.max(held, promised) : 0; }
    }

    /** @param atHand on the site or in the making, @param coming with somebody who is out for it */
    record Cover(int atHand, int coming) {
        /** Who has the inputs in the pack does not wait for somebody who is still looking for the same thing far away. */
        int counts(boolean maker) { return maker ? atHand : atHand + coming; }
        int missing(int left, boolean maker) { return Math.max(0, left - counts(maker)); }
    }

    static <T> Cover cover(List<Hand<T>> others) {
        int here = 0, coming = 0;
        for (var hand : others) {
            here += hand.atHand();
            coming += hand.coming();
        }
        return new Cover(here, coming);
    }

    /**
     * Ticks for which nobody makes a piece again that a mate has, when that takes wood the house is short of. One who is out for something else brings
     * it whenever that is done: twelve stairs went along to the trees, and eighteen cells waited for them for 2,300 ticks.
     */
    static int patience(boolean afar) { return afar ? HOLD : SOON; }

    /**
     * Whether the wall can count on this piece in somebody's pack. A scout for sand had 40 logs along, 142 blocks from a lodge
     * whose roof waited for 20. They covered the bill, so nobody else was sent for any.
     *
     * @param awayFor what its owner is out for, away from the site and not on the way back yet, or null
     */
    static boolean counts(String item, String awayFor) { return awayFor == null || awayFor.equals(item) || FieldMaterials.substitute(awayFor).equals(item); }

    /** What lies in packs on the site, whether anybody gets on with it or not. */
    static <T> int stock(List<Hand<T>> others) {
        int all = 0;
        for (var hand : others) if (hand.here()) all += hand.held;
        return all;
    }

    /**
     * Sand and stone for the furnaces, in packs on the site and with those who are out for it. Nobody has to lay these, so it does
     * not matter for how long their owner has laid nothing: whoever has some fills a furnace with it.
     */
    static <T> int raw(List<Hand<T>> others) {
        int all = 0;
        for (var hand : others) all += Math.max(hand.here() ? hand.held : 0, hand.atHand()) + hand.coming();
        return all;
    }

    /**
     * The others here have all that is still missing. Whoever has it may be up on a pillar and hand nothing over just now.
     * To ask again in a moment is quicker than any trip, as long as they have not sat on it for too long.
     */
    static <T> boolean soon(List<Hand<T>> others, int left) {
        int all = 0;
        for (var hand : others) if (hand.here() && hand.idle <= SOON) all += hand.held;
        return all >= left;
    }

    /**
     * Whether somebody who is to hand its stock over goes on with it instead.
     * @param planned the house needs these as blocks, @param spared asked for what the owner has over beside its own work,
     * @param idle ticks for which it laid none
     */
    static boolean keeps(boolean planned, boolean spared, int idle) { return planned && !spared && idle <= HOLD; }

    /**
     * Who should hand its stock over: somebody close by who has it, has a free moment soon and does not get it laid.
     * Enough for the whole need comes first, then the shorter way. Null when nobody has any to spare.
     */
    static <T> Hand<T> donor(List<Hand<T>> others, int need, double reach) { return donor(others, need, reach, hand -> true); }

    /** What all those together would give who could be asked for it. */
    static <T> int spare(List<Hand<T>> others, double reach) {
        int all = 0;
        for (var hand : others) if (hand.gives(reach)) all += hand.held;
        return all;
    }

    /** The best one who also gets there. Asks for the way of no more than {@link #WAYS} of them. */
    static <T> Hand<T> donor(List<Hand<T>> others, int need, double reach, Predicate<Hand<T>> arrives) { return donor(others, need, reach, Hand::away, arrives); }

    /** @param way blocks from each of them to the one who asks. How far they are from the plot says nothing about that: on the roof it is none. */
    static <T> Hand<T> donor(List<Hand<T>> others, int need, double reach, ToDoubleFunction<Hand<T>> way, Predicate<Hand<T>> arrives) {
        var left = new ArrayList<>(others);
        for (int i = 0; i < WAYS; i++) {
            var best = best(left, need, reach, way);
            if (best == null || arrives.test(best)) return best;
            left.remove(best);
        }
        return null;
    }

    private static <T> Hand<T> best(List<Hand<T>> others, int need, double reach, ToDoubleFunction<Hand<T>> way) {
        Hand<T> best = null;
        double score = Double.NEGATIVE_INFINITY;
        for (var hand : others) {
            if (!hand.gives(reach)) continue;
            double s = 4 * Math.min(hand.held, need) - way.applyAsDouble(hand);
            if (s > score) { score = s; best = hand; }
        }
        return best;
    }

    /**
     * How long the same two do not try again when no way is known between them. At a lodge somebody came home over a slope with 45 logs for the last
     * 23 cells, and four without work asked at that moment. For the next 400 ticks none of them did, and by then the logs counted as being laid.
     * @param outside blocks between the holder and the plot, @param home ticks since it came back with something. Whoever stays out there is asked less often.
     */
    static int closed(double outside, int home) { return outside > 0 && home <= HOLD ? COMING : NO_WAY; }

    /**
     * How many pieces one of several without work asks for. The first one asked for all that was missing, 22 logs in five places, and three went on standing about.
     * @param missing pieces that nobody lays yet, @param row blocks that go up one after the other from its own cell on
     * @param others more builders without work and without such a piece
     */
    static int part(int missing, int row, int others) {
        return others <= 0 ? missing : Math.min(missing, Math.max(Math.max(RowHold.LEAST, row), Math.ceilDiv(missing, others + 2)));
    }

    /** Neither of two packs pays for one turn of a recipe that takes so many of a kind, and both together do. */
    static boolean joins(int mine, int theirs, int whole) { return mine > 0 && mine < whole && theirs > 0 && theirs < whole && mine + theirs >= whole; }

    /**
     * Of three rests no two may make a whole one. Then the largest takes them all, one after the other. At the end of a scene of the 25th the
     * last four stones lay in three packs, and the house was never finished.
     * @param all that lies in such packs, with this one
     * @param first of two with the same number this one takes
     */
    static boolean joins(int mine, int theirs, int whole, int all, boolean first) {
        return joins(mine, theirs, whole) || mine > 0 && mine < whole && theirs > 0 && all >= whole && (mine > theirs || mine == theirs && first);
    }

    /**
     * Whether somebody waits for a mate who has the rest of one turn at the bench. For what comes out of a fire only among the last blocks: at four lodges of
     * the 26th 76 of them asked for one to three burnt stones, 69 stones came, and that was 640 ticks of waiting for each brick. Others are burnt on top
     * for the odd ones now, see {@link SupplyPlan#spare}.
     * @param burnt it comes out of a furnace, @param few hardly anything else is left to do
     */
    static boolean waitsForRest(boolean burnt, boolean few) { return !burnt || few; }

    /** Things a resident carries for itself. No other crew asks for them. */
    static boolean personal(String item) {
        return item.equals("crafting_table") || item.equals("furnace") || item.equals("torch") || item.equals("ladder")
                || item.equals("chest") || item.equals("water_bucket") || item.endsWith("_bed");
    }

    /** Admission estimate only. Count scarce ingredients through the vanilla batch sizes
     * without running the recipe planner for every resident. A delivery still needs a real trip. */
    record Inputs(int clay, int moss, int glass, int wool) {
        boolean missing() { return clay > 0 || moss > 0 || glass > 0 || wool > 0; }

        int brings(Map<String, Integer> pack, int directWool) {
            return Math.min(clay, pack.getOrDefault("clay_ball", 0))
                    + Math.min(moss, pack.getOrDefault("moss_block", 0) + pack.getOrDefault("vine", 0))
                    + Math.min(glass, pack.getOrDefault("glass", 0))
                    + Math.min(wool, Math.max(0, pack.getOrDefault("white_wool", 0) - directWool));
        }
    }

    static int stairWool(Map<String, Integer> due, int stairsHeld) {
        return 6 * Math.ceilDiv(Math.max(0, due.getOrDefault("white_wool_stairs", 0) - stairsHeld), 4);
    }

    static Inputs inputs(Map<String, Integer> due, Map<String, Integer> held) {
        java.util.function.ToIntFunction<String> left = item -> Math.max(0,
                due.getOrDefault(item, 0) - held.getOrDefault(item, 0));
        // Six brick blocks make six walls. Spend held blocks before pricing the kiln run.
        int blocks = Math.max(0, due.getOrDefault("bricks", 0) + 6 * Math.ceilDiv(left.applyAsInt("brick_wall"), 6)
                - held.getOrDefault("bricks", 0));
        int clay = 4 * blocks + 3 * left.applyAsInt("flower_pot") - held.getOrDefault("brick", 0)
                - held.getOrDefault("clay_ball", 0);
        int moss = left.applyAsInt("mossy_cobblestone") + left.applyAsInt("mossy_stone_bricks")
                - held.getOrDefault("moss_block", 0) - held.getOrDefault("vine", 0);
        int glass = 6 * Math.ceilDiv(left.applyAsInt("glass_pane"), 16) - held.getOrDefault("glass", 0);
        // Reserve the wool blocks themselves before pricing the remaining stair batches.
        int wool = stairWool(due, held.getOrDefault("white_wool_stairs", 0))
                - Math.max(0, held.getOrDefault("white_wool", 0) - due.getOrDefault("white_wool", 0));
        return new Inputs(Math.max(0, clay), Math.max(0, moss), Math.max(0, glass), Math.max(0, wool));
    }

    /** Whether a bill still has a use for an item, as it is or as an ingredient. Follows at most 256 items. */
    static boolean uses(String item, Map<String, Integer> bill, List<SchematicMaterials.Recipe> recipes) {
        Set<String> wanted = new HashSet<>();
        for (var e : bill.entrySet()) if (e.getValue() > 0) wanted.add(e.getKey());
        for (int depth = 0; depth < 4 && !wanted.contains(item) && wanted.size() <= 256; depth++) {
            var inputs = new HashSet<String>();
            for (var recipe : recipes) if (wanted.contains(recipe.output())) for (var slot : recipe.slots()) inputs.addAll(slot);
            if (!wanted.addAll(inputs)) break;
        }
        return wanted.contains(item) || wanted.size() > 256;
    }
}
