package dev.olympus.server;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the crew's time goes into while the ground of a plot is still there: at the ground by what is dug and what is done, and away from it
 * by what is fetched. Counters for the log, nothing here decides anything.
 */
final class GroundTime {
    enum Stuff { EARTH, SAND, ROCK, TREE, PLANT }

    /** Why somebody who has just dug a cell digs no other one from the same place, the last one that came nearest to it. */
    enum Stand { DIGS, NONE, LAYER, TRUNK, TAKEN, AVOIDED, KIND, UNDER, TOOL, HIDDEN, LAYS, LEAVES }

    /** What a builder is at while ground is left. */
    enum Hand { DIGS, LAYS, FIRE, OUT, ELSE }

    /** Items told apart at most. */
    private static final int ITEMS = 32;
    private final int[][] ticks = new int[Stuff.values().length][SiteStats.Use.values().length];
    private final int[] cells = new int[Stuff.values().length];
    /** Trips begun and builder ticks for each item, both while ground was left. */
    private final Map<String, int[]> trips = new HashMap<>();
    /** Floor blocks given up under ground, by what keeps this builder from the ground, and what it did next. */
    private final Map<String, Integer> buried = new HashMap<>(), next = new HashMap<>();
    /** Trips begun, by what let that builder go from the ground. */
    private final Map<String, Integer> gone = new HashMap<>();
    private int left, lost;
    private final int[] stands = new int[Stand.values().length], hands = new int[Hand.values().length];

    static Stuff of(BlockState state) {
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) return Stuff.TREE;
        if (state.is(BlockTags.DIRT) || state.is(Blocks.GRASS_BLOCK)) return Stuff.EARTH;
        if (state.is(BlockTags.MINEABLE_WITH_SHOVEL) && !state.is(Blocks.SNOW)) return Stuff.SAND;
        return state.is(BlockTags.MINEABLE_WITH_PICKAXE) ? Stuff.ROCK : Stuff.PLANT;
    }

    /** Once for each worker and tick with a cell of ground to clear. */
    void spent(Stuff stuff, SiteStats.Use use) { ticks[stuff.ordinal()][use.ordinal()]++; }

    /** The cell is out of the way. */
    void dug(Stuff stuff) { cells[stuff.ordinal()]++; }

    /** Somebody gave the cell up after this many ticks. They are among those spent. */
    void gaveUp(int spent) {
        left++;
        lost += spent;
    }

    /** Somebody has dug a cell and looks for the next one from there. */
    void stands(Stand why) { stands[why.ordinal()]++; }

    /** Once for each worker and tick while ground is left. */
    void hand(Hand hand) { hands[hand.ordinal()]++; }

    /** Somebody could not lay a block of the floor. @param why what keeps the same builder from digging out the ground on it */
    void floorGivenUp(String why) { buried.merge(why, 1, Integer::sum); }

    /** What the same builder did next: that very ground, other ground, or something else. */
    void then(String what) { next.merge(what, 1, Integer::sum); }

    /** Somebody sets out while ground is left. @param why what let this one go */
    void gone(String why) { gone.merge(why, 1, Integer::sum); }

    /** Once for each worker and tick on a trip for this item. @param begun the first tick of the trip */
    void out(String item, boolean begun) {
        if (trips.size() >= ITEMS && !trips.containsKey(item)) return;
        var trip = trips.computeIfAbsent(item, key -> new int[2]);
        if (begun) trip[0]++;
        trip[1]++;
    }

    /** For each kind of ground the cells, and the ticks for the way, the cut, the look and everything else. Then the trips by their ticks. */
    String line() {
        var text = new StringBuilder();
        for (var stuff : Stuff.values()) {
            var used = ticks[stuff.ordinal()];
            int sum = 0;
            for (int t : used) sum += t;
            if (sum == 0 && cells[stuff.ordinal()] == 0) continue;
            int way = used[SiteStats.Use.WALK.ordinal()] + used[SiteStats.Use.CLIMB.ordinal()], cut = used[SiteStats.Use.CUT.ordinal()], look = used[SiteStats.Use.LOOK.ordinal()];
            text.append(stuff.name().toLowerCase()).append('=').append(cells[stuff.ordinal()]).append("/way:").append(way).append(",cut:").append(cut)
                    .append(",look:").append(look).append(",rest:").append(sum - way - cut - look).append(' ');
        }
        return text + "gaveUp=" + left + "/" + lost + " trips=\"" + trips.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> -e.getValue()[1]).thenComparing(Map.Entry.comparingByKey()))
                .map(e -> e.getKey() + ":" + e.getValue()[0] + "/" + e.getValue()[1]).collect(Collectors.joining(" ")) + "\"" + " floor=" + new java.util.TreeMap<>(buried) + " then=" + new java.util.TreeMap<>(next)
                + (gone.isEmpty() ? "" : " gone=" + new java.util.TreeMap<>(gone)) + standing() + hands();
    }

    private String hands() {
        var text = java.util.Arrays.stream(Hand.values()).filter(hand -> hands[hand.ordinal()] > 0)
                .map(hand -> hand.name().toLowerCase() + ":" + hands[hand.ordinal()]).collect(Collectors.joining(" "));
        return text.isEmpty() ? "" : " hands=\"" + text + "\"";
    }

    private String standing() {
        var text = java.util.Arrays.stream(Stand.values()).filter(why -> stands[why.ordinal()] > 0)
                .map(why -> why.name().toLowerCase() + ":" + stands[why.ordinal()]).collect(Collectors.joining(" "));
        return text.isEmpty() ? "" : " stands=\"" + text + "\"";
    }
}
