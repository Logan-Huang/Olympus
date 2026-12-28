package dev.olympus.server;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The last pieces of a kind in a pack from which they reach neither the wall nor anybody else. At a lodge with 1,236 of 1,240 blocks
 * laid both doors were with somebody in the loft who knew no way down. The crew waited 1,400 ticks for them with a hundred boards
 * in its packs, and the house was never finished.
 *
 * <p>Such a pack does not count until something comes out of it. One of the crew makes a spare one, and if the first turns up
 * after all it stays over. Pure: the site hands in what it sees.
 */
final class SparePieces {
    /** With so many open blocks of a kind at most a spare piece costs less than the wait. */
    static final int FEW = 4;
    /** Ticks after which whoever can make the piece right now does so at the end of the work. A mate with nothing else to do lays it within these. */
    static final int SOONER = 100;
    /** Ticks for which nobody else starts on a spare of the same kind. */
    static final int ORDER = 1200;

    private record Order(String maker, int since) {}

    private final Set<String> lost = new HashSet<>();
    private final Map<String, Integer> made = new HashMap<>();
    private final Map<String, Order> orders = new HashMap<>();

    static boolean few(int left) { return left > 0 && left <= FEW; }

    /**
     * Whether these are made for the work and not for the wall. The plan of a lodge has two furnaces of its own. So every furnace in a pack was one of the
     * last pieces, one builder made the spare for all, and the others stood by with 45 stones each: five furnaces for a thousand ticks where the house was
     * worth 25.
     * @param standing furnaces of the site, @param wanted how many it is worth
     */
    static boolean tool(String item, int standing, int wanted) { return item.equals("furnace") && standing < wanted; }

    /** A gift out of this pack has failed, or nobody knows a way for it. @param pack see {@link CrewGift#pair} */
    void lose(String pack) { lost.add(pack); }
    /** One came out of this pack after all. */
    void moves(String pack) { lost.remove(pack); }
    boolean lost(String pack) { return lost.contains(pack); }

    /** Somebody has just come from the bench with it, and that one gets the time to lay it. */
    void made(String pack, int now) {
        lost.remove(pack);
        made.put(pack, now);
    }

    /**
     * Whether the crew counts on the piece in this pack. Without a gift that failed only a long wait says otherwise, because a trip
     * for the one stone that a mate on a pillar has takes far longer. After a failed gift the owner has as long as a mate waits
     * for one at all. In the loft one went for the doorway again and again, for 1,300 ticks, and never got there.
     * @param at   its owner lays it at the moment, or takes it to somebody
     * @param idle ticks for which it was wanted and its owner has laid none
     */
    boolean counts(String pack, boolean at, int idle, int now) {
        if (lost.contains(pack)) return at && idle <= CrewStock.HOLD;
        return at || Math.min(idle, now - made.getOrDefault(pack, now - idle)) <= CrewStock.SOON;
    }

    /** One makes the spare for all. Five would make five doors. */
    boolean free(String item, String who, int now) {
        var order = orders.get(item);
        return order == null || order.maker.equals(who) || now - order.since > ORDER;
    }

    void order(String item, String who, int now) { orders.put(item, new Order(who, now)); }

    /** That one has got nowhere with it. */
    void over(String item, String who) {
        var order = orders.get(item);
        if (order != null && order.maker.equals(who)) orders.remove(item);
    }
}
