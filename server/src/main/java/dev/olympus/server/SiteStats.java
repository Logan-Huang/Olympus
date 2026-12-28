package dev.olympus.server;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;

/**
 * What a crew did with its time on one site. Counters only: nothing here decides anything.
 * A work tick is a server tick in which at least one worker of the site had its turn.
 */
final class SiteStats {
    /** What one worker spent one tick on. */
    enum Use { PLACE, WALK, CLIMB, CUT, FETCH, LOOK, WAIT }

    private static final int CELLS = 4096;
    private static final Pattern PLACE = Pattern.compile("-?\\d+, -?\\d+, -?\\d+");
    private final int[] uses = new int[Use.values().length];
    private final Map<String, Integer> reasons = new HashMap<>(), waits = new HashMap<>();
    private final Map<BlockPos, Integer> cells = new HashMap<>();
    private int dug, digging, shovelled;
    private int seen = Integer.MIN_VALUE, ticks, deferred, raised, passed, lowered, faces, stations, planned, paid, last, longest, reportedPaid, searches;
    private long searched, slowest, packed;

    /** Once for each worker and tick. */
    void worked(int now, Use use, String reason) {
        if (now != seen) {
            seen = now;
            ticks++;
        }
        uses[use.ordinal()]++;
        if (use == Use.WAIT && reason != null) count(waits, plain(reason));
    }

    /** @return how often the crew has put off this cell, or 0 past the limit of cells */
    int deferred(BlockPos at, String why) {
        deferred++;
        count(reasons, plain(why));
        return cells.size() < CELLS || cells.containsKey(at) ? cells.merge(at.immutable(), 1, Integer::sum) : 0;
    }

    /** A block the crew has paid for and seen standing. */
    void verified() {
        paid++;
        longest = Math.max(longest, ticks - last);
        last = ticks;
    }

    /** One of them laid while walking or climbing. */
    void passed() { passed++; }

    void raised() { raised++; }
    void lowered() { lowered++; }
    void face() { faces++; }
    /** A builder chose a place to stand and this many blocks to lay from there.
     * @param pack how many blocks for the rest of the plan it carried. Far more than that, and it is the open cells that are few */
    void station(int cells, int pack) { stations++; planned += cells; packed += pack; }

    /** A cell of ground is out of the way. */
    void dug(boolean shovel) {
        dug++;
        if (shovel) shovelled++;
    }

    /** Once for each worker and tick with a cell of ground to clear: on the way to it, at it and after it. */
    void digging() { digging++; }

    /** Time spent on one look for a place to stand. */
    void searched(long nanos) {
        searches++;
        searched += nanos;
        slowest = Math.max(slowest, nanos);
    }

    /** Falls that hurt, and the health they cost. */
    private int falls;
    private double bruises;

    /** One look at each builder and tick. @param before the health at the look before, @param fell whether the last hurt was a fall */
    void fell(double before, double health, boolean fell) {
        if (!fell || health >= before) return;
        falls++;
        bruises += before - health;
    }

    String falls() { return falls + "/" + Math.round(bruises); }

    int ticks() { return ticks; }
    int paid() { return paid; }
    int deferrals() { return deferred; }
    /** Cells of ground cleared so far. */
    int cleared() { return dug; }
    int scaffoldUp() { return raised; }
    int scaffoldDown() { return lowered; }
    int faces() { return faces; }
    /** Work ticks since the last paid block, and the longest such stretch so far. */
    int gap() { return ticks - last; }
    int longestGap() { return Math.max(longest, gap()); }
    int spent(Use use) { return uses[use.ordinal()]; }
    int deferrals(String part) { return reasons.entrySet().stream().filter(e -> e.getKey().contains(part)).mapToInt(Map.Entry::getValue).sum(); }
    /** The cells put off most often, as offsets from the corner of the plan. */
    String cells(BlockPos origin, int most) {
        return cells.entrySet().stream().sorted(Map.Entry.<BlockPos, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(e -> e.getKey().asLong())).limit(most)
                .map(e -> e.getKey().subtract(origin).toShortString().replace(" ", "") + "x" + e.getValue()).collect(Collectors.joining(" "));
    }
    String reasons(int most) { return top(reasons, most); }
    String waits(int most) { return top(waits, most); }

    /** One line for the log. */
    String line(BlockPos origin) {
        int gained = paid - reportedPaid;
        reportedPaid = paid;
        var time = new StringBuilder();
        for (var use : Use.values()) time.append(time.isEmpty() ? "" : ",").append(use.name().toLowerCase()).append(':').append(uses[use.ordinal()]);
        return "ticks=" + ticks + " paid=" + paid + " gained=" + gained + " gap=" + gap() + " longestGap=" + longestGap() + " time=" + time
                + " deferred=" + deferred + " scaffold=" + raised + "/" + lowered + " faces=" + faces + " passing=" + passed + " stations=" + stations + " planned=" + planned
                + " pack=" + packed / Math.max(1, stations)
                + " ground=" + dug + "/" + digging + " shovelled=" + shovelled + " searches=" + searches + " micros=" + searched / 1000 / Math.max(1, searches) + "/" + slowest / 1000
                + " reasons=\"" + reasons(4) + "\" waits=\"" + waits(3) + "\" cells=\"" + cells(origin, 5) + "\"";
    }

    private static String plain(String why) { return PLACE.matcher(why).replaceAll("*"); }
    private static void count(Map<String, Integer> map, String key) { if (map.size() < 256 || map.containsKey(key)) map.merge(key, 1, Integer::sum); }
    private static String top(Map<String, Integer> map, int most) {
        return map.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(most).map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining("; "));
    }
}
