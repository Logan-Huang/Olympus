package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Who goes to look for what the house takes and nobody has seen. In an order of the 26th December, 25 people and the first design on a hill, the posts at the
 * corners were spruce and everything above hangs on them. Two looked for one, each for a cell of its own and one after the other, and the first spruce was seen after 16,000
 * ticks, 500 blocks to the east. A few leave in the first ticks, each to another side and all of them for everything that nobody has seen. Till then nobody else sets out for it.
 * No fixed job: it is whoever asks for work with nothing in the pack that the site could use.
 *
 * <p>First all round close by, then far out. Eight straight ways of 512 and 768 blocks ended after 120 to 392, since each had its ticks, and a pond 150 blocks to the
 * northwest lay between two of them. People see trees 96 blocks away. So a scout looks at two sides of the near circle, goes on outwards from there, over to the next side and
 * home. Four such ways show nearly all trees up to 300 blocks and two thirds of them up to 600, and eight show nine tenths. Eight straight ones would show half.
 *
 * <p>Sand and clay lie low. On flat ground a beach eight blocks down shows from 32 blocks and no further, and a scout went past one at 39. When such a kind is what the wall waits
 * for first, there are two smaller circles before the near one. Two scouts then see seven of ten such places up to 240 blocks in 6,000 ticks, and less than half of them with the near one alone.
 * Pure, unit tested.
 */
final class Scouts {
    /** So many at once, for one kind alone, and builders of the crew for each of them. */
    static final int MOST = 4, EACH = 2, SHARE = 3;
    /** What is seen this close to a scout is worth its stop. Others go for what lies further off. */
    static final int NEAR = 80;
    /** Ticks after the order within which people see what stands round them. */
    static final int GRACE = 100;
    /** Blocks from the site to the near circle and to the far one, and to those within for what lies on the ground. */
    static final int ROUND = 200, FAR = 512;
    private static final int[] INNER = {70, 135};
    /** The time of day from which nobody sets out beyond the near circle any more, and at which a scout out there turns round. */
    static final int LATE = 9_000, DUSK = 12_000;

    /** From one side of a circle to the next. @param from as a player looks, south is 0, @param again somebody has been on the first part of it */
    record Way(float from, float to, int reach, boolean again) {
        static Way side(int from, int reach) { return new Way(from, (from + 45) % 360, reach, false); }
        boolean near() { return reach <= ROUND; }
    }

    /** Two who leave go to opposite sides. */
    private final Deque<Way> inner = new ArrayDeque<>(), near = new ArrayDeque<>(), far = new ArrayDeque<>(), last = new ArrayDeque<>();
    private List<String> unseen = List.of();
    /** Nobody has seen any of these since the order. */
    private Set<String> never;
    private boolean early, walls, evening;
    private int empty, round;

    Scouts() {
        for (int reach : INNER) for (int side : new int[]{270, 90, 0, 180}) inner.add(Way.side(side, reach));
        for (int side : new int[]{270, 90, 0, 180}) {
            near.add(Way.side(side, ROUND));
            // They end on the side on which the near ones do, and what is left between them comes last.
            far.add(Way.side(side, FAR));
            last.add(Way.side((side + 45) % 360, FAR));
        }
    }

    /** Kinds that show from afar or lie in the open. Herds, ores and what a field gives are found in other ways. */
    static boolean kind(String item) {
        if (HouseEnvelope.log(item)) return item.endsWith("_log");
        if (FieldMaterials.source(item)) return !FieldMaterials.BURIED.contains(item);
        var wild = WildSource.of(item);
        return wild != null && !wild.animal() && wild.yield() != WildSource.Yield.LEAD && wild.tool() != WildSource.Tool.SILK;
    }

    /** Hidden by the next rise of the ground. Trees and what grows on them or as high as a house shows from afar. */
    static boolean low(String item) {
        var wild = WildSource.of(item);
        return !item.endsWith("_log") && (wild == null || wild.shape() != WildSource.Shape.CROWN && wild.shape() != WildSource.Shape.STALK);
    }

    /** Ticks for a block of the way there and back, for the load itself, and those that one builder of the crew spends for each block of a house, all told. */
    private static final int WAY = 20, LOAD = 1_000, BLOCK = 150;
    /** Nearer than this a trip is like any other. */
    private static final int AWAY = 96;

    /**
     * Whether somebody has to leave now for a place that somebody has seen, or the wall gets there first. Four stairs for the roof send nobody away while
     * the pit is still empty.
     * @param blocks to the nearest place, @param ahead open blocks that are laid before the first one of it, @param crew builders
     */
    static boolean far(double blocks, int ahead, int crew) { return blocks >= AWAY && late(blocks, 0, ahead, crew); }

    /**
     * The same for what is dug out of a bed, by the place that makes the load complete and not by the nearest one. On the second seed sand lay 44 blocks
     * away, and eight more places had to be dug out for the panes.
     * @param blocks to the last place that it takes, or less than 0 when nobody has seen enough, @param nearest place, @param fire ticks that the pieces take in the furnaces
     */
    static boolean poor(double blocks, double nearest, int fire, int ahead, int crew) {
        double way = blocks < 0 ? Math.max(nearest, AWAY) : blocks;
        return way > Math.max(NEXT, nearest) && late(way, fire, ahead, crew);
    }
    /** With enough of it within so many blocks nobody has to hurry. */
    private static final int NEXT = 48;

    private static boolean late(double blocks, int fire, int ahead, int crew) { return blocks * WAY + LOAD + fire >= (double) ahead * BLOCK / Math.max(1, crew); }

    /**
     * @param order what nobody has seen, what the wall waits for first at the front and pots and flowers at the end, @param early the first of it holds up more than half of what is still open
     * @param walls some of it holds the house up. For flowers and pots nobody leaves the near circle
     */
    void look(List<String> order, boolean early, boolean walls) {
        unseen = List.copyOf(order);
        if (never == null) never = new HashSet<>(order);
        else never.retainAll(order);
        this.early = early;
        this.walls = walls;
    }

    /**
     * The near circles are walked at any hour, for that is no further than people go for wood or stone at night. Whoever orders a house at sundown must not wait ten minutes
     * until the morning before anybody looks for the sand. Far out it is dark on every side, and there is no house to go to.
     */
    void at(long clock) { evening = Math.floorMod(clock, 24_000L) >= LATE; }

    /** All that is left to look at is far out, and waits for the morning. */
    boolean tomorrow() { return evening && !unseen.isEmpty() && !open() && beyond(); }

    private Set<String> lacking;

    /**
     * Those that the bill before this one lacked as well. A piece that somebody has just laid or thrown to a mate is in no pack and not in the wall yet, and four
     * people once set out over a single pane and were called back a second later. The first bill of a house counts at once, for nothing is under way then.
     */
    Set<String> lasting(Set<String> now) {
        var both = new HashSet<>(now);
        if (lacking != null) both.retainAll(lacking);
        lacking = Set.copyOf(now);
        return both;
    }

    List<String> unseen() { return unseen; }

    /**
     * The open blocks without those that take something nobody has seen: the panes of a house far from any sand. The rest goes on without them, to the last flower.
     * At a lodge on the default seed 96 panes had no sand, and its three doors waited for the last pane from tick 14,481 to the end.
     * @param raws the raw materials in one piece of an item
     */
    Map<String, Integer> without(Map<String, Integer> open, Function<String, Set<String>> raws) {
        if (unseen.isEmpty()) return open;
        var rest = new HashMap<>(open);
        rest.keySet().removeIf(item -> open.get(item) > 0 && raws.apply(item).stream().anyMatch(unseen::contains));
        return rest;
    }

    /** Those of them that nobody has seen since the order. The others are all gone, or too far away by now. */
    List<String> neverSeen() { return never == null ? List.of() : unseen.stream().filter(never::contains).toList(); }

    /** How many of the crew look at the same time. Two are enough for one kind or for what the house takes near its end, and a crew of two has nobody to spare. */
    int heads(int crew) { return crew < SHARE ? 0 : Math.min(Math.min(early ? MOST : MOST / 2, EACH * unseen.size()), Math.ceilDiv(crew, SHARE)); }

    /** @param out scouts on their way */
    boolean sends(int crew, int out) { return !unseen.isEmpty() && open() && out < heads(crew); }

    /** Whether anything is left that is worth a way. The last ones only for what the house stands still for. */
    private boolean open() { return within() || outside(); }

    private boolean outside() { return !near.isEmpty() || !evening && beyond(); }

    private boolean beyond() { return walls && (!far.isEmpty() || early && !last.isEmpty()); }

    /** The inner circles are next: at once for a kind that the wall waits for first, and for any other one when nothing else is left to look at. */
    private boolean within() { return !inner.isEmpty() && !unseen.isEmpty() && (low(unseen.getFirst()) || !outside() && unseen.stream().anyMatch(Scouts::low)); }

    /**
     * Nobody else goes for this as long as scouts look for it, and nobody at all where they have found none: any other search turns round long before they did. On the 26th
     * sixteen went for spruce for 52,615 ticks, half of them after the scouts, and not one saw any. What somebody has seen before is a search like any other.
     */
    boolean holds(String item, int crew, int out) { return unseen.contains(item) && heads(crew) > 0 && (out > 0 || open() || never.contains(item)); }

    /** Whether to tell whoever ordered the house. Two have come home from far out without any, when all of the near circle has been looked at, or there is nothing left to look at. */
    boolean lost(String item, int out) { return never != null && never.contains(item) && (empty >= EACH || out == 0 && !open() && !beyond()); }

    /**
     * They have been everywhere they go, and nobody knows a place for it. All that is left is a long way out with a pack for a stack of it, see {@link TimberSearch}. What
     * somebody has seen is an ordinary load, however far off it is, and a second kind of trip for the same wood would bring most of it twice.
     */
    boolean spent(String item, int out) { return unseen.contains(item) && (lost(item, out) || out == 0 && !open() && !beyond()); }

    Way next() { return within() ? inner.removeFirst() : near.isEmpty() ? outwards(null) : near.removeFirst(); }

    /** Where a scout goes on that has come to the end of its way, or null for home. The nearest side close by first. */
    Way onward(Way way) {
        if (way.reach() == ROUND) round++;
        if (!way.near()) return null;
        var ways = within() ? inner : near;
        // One circle after the other.
        var next = ways.stream().min(java.util.Comparator.comparingInt(Way::reach).thenComparing(w -> turn(way.to(), w.from()))).orElse(null);
        if (next != null) ways.remove(next);
        return next != null ? next : outwards(way);
    }

    private Way outwards(Way from) {
        if (!walls || evening) return null;
        for (var ways : List.of(far, last)) {
            if (ways.isEmpty() || ways == last && !early) continue;
            var next = from == null ? ways.getFirst() : ways.stream().min(java.util.Comparator.comparingDouble(w -> turn(from.to(), w.from()) + turn(from.to(), w.to()))).orElseThrow();
            ways.remove(next);
            return next;
        }
        return null;
    }

    private static double turn(float from, float to) { return Math.abs(((to - from) % 360 + 540) % 360 - 180); }

    /** Somebody has walked each side of the near circle to its end, and there is more to look at further out. */
    boolean round() { return round >= 4 && walls; }

    /** It did not get away from the site, or was stopped on the way out. Somebody else goes there. */
    void again(Way way) { of(way).addFirst(way); }

    /**
     * A scout is on the way home. @param way the one it was on, @param open part of it is left, because of a load, for hunger or at dusk. Then it is walked once more.
     * @return whether somebody else goes there
     */
    boolean back(Way way, boolean open, boolean brings) {
        if (!brings && !open && !way.near()) empty++;
        if (!open || way.again()) return false;
        of(way).addLast(new Way(way.from(), way.to(), way.reach(), true));
        return true;
    }

    private Deque<Way> of(Way way) { return way.reach() < ROUND ? inner : way.near() ? near : way.from() % 90 == 0 ? far : last; }

    /** Something is left to look for on this way. @param kinds what the scout set out for */
    boolean goes(Collection<String> kinds) { return unseen.stream().anyMatch(kinds::contains); }

    /**
     * Whether a scout turns round with a load of this. Only for what the wall waits for first or when it has nothing else to look for: one of the 26th came home from 190 blocks
     * out with a single sand, and nobody looked for spruce on that side again. It has seen the place, and somebody else goes there.
     * @param kinds what it set out for, @param open pieces that nobody brings yet, @param due all that the house takes
     */
    boolean brings(String item, List<String> kinds, int open, int due) {
        return open > 0 && (!goes(kinds) || item.equals(kinds.getFirst()) && 4 * open >= Math.min(due, FirstLoad.LOAD));
    }

    static List<String> sides(Way way) { return new ArrayList<>(List.of(side(way.from()), side(way.to()))); }

    private static String side(float yaw) { return List.of("south", "southwest", "west", "northwest", "north", "northeast", "east", "southeast").get(Math.floorMod(Math.round(yaw / 45), 8)); }
}
