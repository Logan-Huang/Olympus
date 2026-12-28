package dev.olympus.server;

import java.util.Map;
import java.util.function.Predicate;

/**
 * Who fells a tree on the way to a new house, and who walks straight there. At the lodge of seed 1 nineteen of twenty-five came out of the
 * wood with empty packs, cleared sand at the site and were back at the same trees 1,500 ticks later. Nobody keeps such a job: it is asked
 * once for each of them, by what the house lacks at that moment. Pure, unit tested.
 */
final class FirstLoad {
    /** So many go straight there: for the look at the ground, for the plot and for the first pit. */
    static final int STRAIGHT = 6;
    /** Logs in the pack that are a pickaxe with something left for a mate. Whoever has those is waited for. */
    static final int ENOUGH = 4;
    /** Blocks from where somebody stands, or from the way, within which a known tree is worth the stop. */
    static final int BESIDE = 48;
    /** Boards that somebody with a pickaxe takes down to the rock: four logs. Whoever has more brings the wood home first. */
    private static final int HANDFUL = 4 * ENOUGH;
    /** In a smaller crew the ground comes before the rock. */
    static final int CREW = 4;
    /** From so many on the first wave goes by shares of the crew. Of less than that six are at the ground first. */
    static final int WAVE = 8;
    /** A whole load of the wave. Two of twelve came home 700 ticks after one of 24: a trip costs 380 ticks and 88 for each log, by 94 trips of four lodges. */
    static final int LOAD = 4 * SupplyPlan.TREE;

    /** Places along the way that are asked for trees. */
    private static final int PLACES = 6;

    /** Nobody has looked at the plot yet. */
    static final int UNSEEN = -1;

    private FirstLoad() {}

    /**
     * Logs to bring along: a whole load for the first wave, and one tree or two for whoever the ground has no work for. Zero for whoever goes straight there.
     * @param crew those who have set out by now, with this one, @param due logs for the house that nobody has or is out for, @param straight others who go there without a load, or are there
     * @param out others who fell a tree on the way, @param ground cells to dig that somebody has seen, with those under them, or {@link #UNSEEN}
     * @param carried logs in the own pack
     */
    static int logs(int crew, int due, int straight, int out, int ground, int carried) {
        if (due <= 0 || carried >= ENOUGH) return 0;
        // Those who go on to the rock fell their first logs with the others. Two at least are at the ground.
        if (crew >= WAVE && out < Math.min(crew - 2, fellers(crew, due, out) + crew / 4)) return Math.clamp(due, SupplyPlan.TREE, LOAD);
        return straight < straight(ground, out) ? 0 : Math.clamp(due, SupplyPlan.TREE, 2 * SupplyPlan.TREE);
    }

    /**
     * How many of the crew are at the trees at once: two fifths, and no more than the house has whole loads for. A house of bricks or stone has few.
     * @param due logs for the house that nobody has or is out for, @param out those who are out for some
     */
    static int fellers(int crew, int due, int out) { return Math.min(2 * crew / 5, out + Math.ceilDiv(Math.max(0, due), LOAD)); }

    /**
     * How many go straight there. At a lodge of the 25th six did, and up to seventeen of 25 were at the trees until the plot was 1,600 ticks old. Five cleared
     * 900 cells, and then 160 boards came home and found no floor to lie on. Never more than half of those who have set out.
     * With nobody near the plot at the order, as at every lodge of that day, it is taken for a hill. On level ground seven of them then have
     * a longer way to the trees. The other way round it was the plot that everybody waited for.
     */
    static int straight(int ground, int out) {
        return Math.max(STRAIGHT, ground == UNSEEN ? out + 1 : Math.min(Math.ceilDiv(ground * GroundShare.CELL, GroundShare.SPAN), out + 1));
    }

    /** Blocks from the plot from which on nobody works at the house yet. */
    private static final int OUT = 10;

    /**
     * Whether somebody on the way to a new house makes the first pickaxe where they stand, and need not go to the site first. At seven lodges of the 26th
     * 29 of the first 38 did, for 158 ticks in the median, and then went out to the rock. All the wood for it is in the pack, and afterwards the pack is one for
     * the rock, see {@link #rock}.
     * @param been whether this one has been at the site, @param away blocks from the plot
     */
    static boolean picksHere(boolean been, int away, Map<String, Integer> held) {
        return !been && away > OUT && ToolWood.boards(held, false) == 0 && !held.containsKey("cobblestone") && !held.containsKey("furnace")
                && wood(held) <= HANDFUL + ToolWood.KEPT * ToolWood.worth("oak_log");
    }

    private static int wood(Map<String, Integer> held) { return held.entrySet().stream().mapToInt(e -> e.getValue() * ToolWood.worth(e.getKey())).sum(); }

    /** With this pack somebody goes to the rock before anything else: no stones or furnace in it that the site could use, and little wood. */
    static boolean rock(Map<String, Integer> held) {
        return !held.containsKey("cobblestone") && !held.containsKey("furnace") && wood(held) <= HANDFUL;
    }

    /** Bricks or panes for free cells with which nobody sets out, and ticks that somebody stays to lay them. After that it goes, or a crew with one pickaxe gets no more stones. */
    static final int FEW = 4, LAYS = 300;

    /**
     * Pieces out of the fire in this pack that could go into the wall at this moment. The whole crew waits for those, and what is only wood has its own limit in
     * {@link #rock}. In a world of the 26th with six at the house two went to the pit with 36 bricks, one of them for 4,900 ticks, while fifteen cells were free for a brick.
     * Smooth stones count for the bricks that the hands make of them.
     * @param free cells that nobody has in hand, by item, @param takes whether this one may lay such blocks now
     */
    static int fired(Map<String, Integer> held, Map<String, Integer> free, Predicate<String> takes) {
        int pieces = 0;
        for (var e : free.entrySet()) if (SmeltPlan.product(e.getKey()) instanceof SmeltPlan.Product product && takes.test(e.getKey())) {
            int made = !product.id().equals(e.getKey()) && product.in() == SupplyPlan.PIECES ? product.items(held.getOrDefault(product.id(), 0)) : 0;
            pieces += Math.min(e.getValue(), held.getOrDefault(e.getKey(), 0) + made);
        }
        return pieces;
    }

    /**
     * How many may be out for wood at the same time while others still dig the ground. At four lodges of the 25th thirteen to fifteen set out before tick
     * 1,000, up to four between 1,000 and 3,000, and thirteen at once when the ground was empty. The house took some 500 logs, 150 were home at 4,000,
     * and the wall waited for boards until 7,000. With a quarter of the crew the next ones left at 2,600, when the first came home, and their 77 logs
     * were there at 5,000. A third of a small crew, and nobody of three. Of a larger one as many as in the first wave, and a sixth more after
     * {@link #second} while each of them has a whole load to go for. Those bring what the wall takes after the first wave is home.
     * @param due logs that the house takes and nobody has or is out for, @param load logs that this one goes for, @param out others who are out for logs
     */
    static boolean woods(int crew, int due, int load, int out, boolean second) {
        if (crew < CREW || load <= 0 || due <= 0) return false;
        if (crew < WAVE) return out < Math.min(crew / 3, Math.ceilDiv(due, load));
        return out < fellers(crew, due, out) || second && due >= LOAD && out < Math.min(crew - 2, 2 * crew / 5 + crew / 6);
    }

    /** Ticks of the work before which nobody follows the first wave, and cells of ground of which there are fewer by then. */
    static final int SECOND = 1_500, LEFT = 150;

    /**
     * Whether more of the crew may leave the ground for the trees and for the rock. At three lodges of the 25th 205, 355 and 397 cells were left at
     * 3,000. The one with the fewest had the fewest logs home and the most blocks laid: the wall waited for the ground and not for the wood.
     * @param left cells to dig, with those under them, @param plot the most there ever were of them, @param ticks of the work so far
     */
    static boolean second(int left, int plot, int ticks) { return ticks >= SECOND && left < Math.max(LEFT, plot / 6); }

    /**
     * How many of those who belong at the rock are there already. A quarter of the crew goes at first, since the boards are laid before the first
     * bricks are out of the fire. The others come from the ground, when that is no longer in everybody's way. For a house of bricks or stone those go at
     * once who have no wood to fell. Of a small crew all of them go at once, as before.
     * @param heads that the stones of the house are worth, @param fellers see there, @param second see there
     */
    static int diggers(int heads, int crew, int fellers, boolean second) {
        return crew >= WAVE && !second ? Math.min(heads, Math.max(2, crew / 4 + Math.max(0, 2 * crew / 5 - fellers))) : heads;
    }

    /**
     * This pack has nothing in it that the site could use, so nothing of it is missed there while somebody is at the trees. At a lodge of the 26th one
     * went with 22 of the last stairs, was away for 1,929 ticks, and fourteen cells came free for them meanwhile.
     * @param piece whether the house still needs blocks of this kind
     */
    static boolean empty(Map<String, Integer> held, Predicate<String> piece) {
        return !held.containsKey("cobblestone") && !held.containsKey("furnace")
                && held.entrySet().stream().mapToInt(e -> e.getValue() * Math.max(ToolWood.worth(e.getKey()), piece.test(e.getKey()) ? 1 : 0)).sum() <= ENOUGH;
    }

    /** Somebody has seen such a tree close to here or to the way there. */
    static boolean beside(ForageMap map, String log, int x, int z, int toX, int toZ, int now, Predicate<ForageMap.Patch> closed) {
        int places = Math.clamp((int) (Math.hypot(toX - x, toZ - z) / BESIDE), 1, PLACES);
        for (int i = 0; i < places; i++) {
            int atX = x + (toX - x) * i / places, atZ = z + (toZ - z) * i / places;
            if (map.lead(log, atX, atZ, atX, atZ, BESIDE, now, closed) != null) return true;
        }
        return false;
    }
}
