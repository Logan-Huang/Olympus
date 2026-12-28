package dev.olympus.server;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who is sent for what. The next free hand goes where the most work is left for each of those who are out for it, so nobody has a
 * fixed job and all materials come in at the same time. At the lodge of the 25th twenty-one were out for wood and one for stone at
 * tick 2,400, because what somebody had only promised to bring counted as brought. Pure, unit tested.
 */
final class Heads {
    private Heads() {}

    /** Ticks for a block of the way, and without a piece at the place, after which somebody else is sent as if nobody were there. */
    private static final int STEP = 5, VAIN = 600;
    /** Ticks for somebody who only looks around, and after which a material that nobody has found takes one head and no more. */
    static final int DRY = 1200;

    /**
     * @param missing pieces in nobody's pack, @param ticks of work in one of them, with its share of the fire
     * @param heads those out for it who still count, @param most places where somebody can work at it
     * @param burns whether it goes through a furnace before anybody can lay it
     */
    record Raw(String item, int missing, double ticks, int heads, int most, boolean burns) {
        private double worth() { return missing * ticks / (1 + heads); }
        private boolean open() { return missing > 0 && heads < most; }
        /** Twelve sand are little work beside 150 logs, but by that alone the panes would be the last thing to come, and then burn. */
        private boolean begins() { return burns && heads == 0; }
        Raw with(int others) { return new Raw(item, missing, ticks, others, most, burns); }
    }

    private static final Comparator<Raw> FIRST = Comparator.comparing((Raw raw) -> !raw.begins()).thenComparingDouble(raw -> -raw.worth()).thenComparing(Raw::item);

    /** Where the next free hand is worth the most, and so on. */
    static List<String> order(Collection<Raw> raws) { return raws.stream().filter(Raw::open).sorted(FIRST).map(Raw::item).toList(); }

    /** How many each material gets when so many hands set out one after the other. */
    static Map<String, Integer> share(Collection<Raw> raws, int hands) {
        var left = new HashMap<String, Raw>();
        for (var raw : raws) left.put(raw.item(), raw);
        for (int i = 0; i < hands; i++) {
            var next = left.values().stream().filter(Raw::open).min(FIRST).orElse(null);
            if (next == null) break;
            left.put(next.item(), next.with(next.heads() + 1));
        }
        var heads = new HashMap<String, Integer>();
        left.forEach((item, raw) -> heads.put(item, raw.heads()));
        return heads;
    }

    /**
     * Whether somebody who is out for a material still counts. Whoever has some does. Without any it is the time at the place, or
     * twice the way as long as it is not there, or a look around when nobody knows a place.
     * @param out ticks since it set out, @param there ticks since it got there or -1, @param way blocks to a place somebody has seen, or -1
     */
    static boolean counts(int brought, int out, int there, int way) {
        return brought > 0 || (there >= 0 ? there <= VAIN : out <= (way < 0 ? DRY : 2 * STEP * way));
    }

    /**
     * Whether the bill takes for covered what somebody who is out still has to bring. Not when nothing has come into the pack for a while, except on the
     * way to a place that somebody has seen, and for the first look round there. At two lodges of the 25th 23 of 95 loads of logs took longer than that
     * to their first log. Others were sent for the same logs, and a hundred were left over.
     * @param idle ticks since anything came into the pack, or since it set out
     */
    static boolean promises(int brought, int idle, int out, int there, int way) {
        return idle <= SupplyPlan.PATIENCE || brought == 0 && way >= 0 && counts(brought, out, there, way);
    }
}
