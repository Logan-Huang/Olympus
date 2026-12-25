package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The furnaces that building crews fill and leave, and what is still in them. A load belongs to a site and not to the
 * worker who brought it: whoever needs the pieces next collects them. Nothing here looks into a furnace. The counts are
 * what the crew put in and saw at the last visit, and the clock tells how much of that must be done by now.
 * Server thread only. Every method goes through at most {@link #LIMIT} furnaces, and once more for each furnace with a few pieces
 * that a wall waits for. A site has fifteen at the most.
 */
final class KilnLoads {
    static final int LIMIT = 192;
    /** Ticks an empty furnace stays reserved for its site, and ticks after which a forgotten load is anybody's. */
    private static final int KEEP = 2400;
    /** Ticks until the crew walks to a furnace again that somebody could not use, and how often it tries. */
    private static final int RETRY = 200, MISSES = 3;
    /** Ticks after which the log calls an empty furnace cold. */
    private static final int COLD = 200;
    /** Pieces that make one brick, how near the next furnace of a row stands, and ticks for which somebody is still at work on the row. */
    private static final int FEW = 4, ROW = 5, ROUND = 400;
    /** A furnace starts with the tick after the fuel is in. */
    private static final int SLACK = 5;

    static final class Kiln {
        final Cell at;
        /** Where somebody stood and used it, and the way back to it. */
        private Cell site, stance;
        private String product;
        /** Pieces that nobody has seen since a restart. The crew has to open the furnace first. */
        private boolean unseen;
        /** Somebody of the crew shut it with nothing left inside, and nobody the crew knows of has used it since. */
        private boolean cleared;
        /** The last one to use it took something out. */
        private boolean taken;
        private int finished, cooking, since, used, retry, misses;
        private Object visitor;

        private Kiln(Cell at) { this.at = at; }

        Cell stance() { return stance; }
        String product() { return product; }
        int total() { return finished + cooking; }
        boolean loaded() { return unseen || total() > 0; }
        /** Nobody got to it several times over. What is in it covers no need until somebody has it. */
        private boolean lost() { return misses >= MISSES; }
        int ready(int now) { return finished + Math.clamp((now - since - SLACK) / SmeltPlan.COOK_TICKS, 0, cooking); }

        /** Somebody took pieces out just now. Those in the next furnace were part of the same round. */
        private boolean emptied(int now) { return taken && now - used <= ROUND; }

        /** Long since done, and its own site has no use for it. */
        private boolean forgotten(int now) { return loaded() && now - since > cooking * SmeltPlan.COOK_TICKS + KEEP; }
    }

    private final Map<Cell, Kiln> kilns = new LinkedHashMap<>();
    /** What the open cells of a site wait for. */
    private final Map<Cell, java.util.Set<String>> hurries = new LinkedHashMap<>();

    /** Blocks could be laid right now if these products were out of the fire. Asked anew every second. */
    void hurry(Cell site, java.util.Set<String> products) {
        hurries.remove(site);
        if (products.isEmpty()) return;
        hurries.put(site, products);
        if (hurries.size() > LIMIT) hurries.remove(hurries.keySet().iterator().next());
    }

    boolean hurried(Cell site, String product) { return hurries.getOrDefault(site, java.util.Set.of()).contains(product); }

    /**
     * Whether so many pieces are worth taking out while the others still burn. Bricks take four stones each, and an odd one would
     * be left over in the pack. That is no reason to let the wall wait: seventy-three stones lay done in the furnaces of a cottage
     * that stood for want of fifty-seven.
     */
    boolean early(Cell site, String product, int done) {
        return done >= SmeltPlan.LEAST && (product.equals("glass") || hurried(site, product));
    }
    /**
     * The same for one furnace. In a row one walk is for all of them, so a few pieces in each are enough: at the lodge of the 25th
     * twenty stones lay done in three furnaces of eight, and nobody came for them before the first eight were through.
     */
    boolean early(Kiln kiln, String product, int done, int now) {
        return early(kiln.site, product, done) || done >= FEW && hurried(kiln.site, product) && kilns.values().stream().anyMatch(other -> other != kiln
                && other.site.equals(kiln.site) && product.equals(other.product) && apart(other.at, kiln.at) <= ROW * ROW
                && (other.ready(now) >= FEW || other.emptied(now)));
    }

    /** Worth a walk: all of it, or a coal's worth of pieces that somebody can use at once. */
    private boolean ripe(Kiln kiln, int now) {
        return kiln.unseen || kiln.total() > 0 && (kiln.ready(now) == kiln.total() || early(kiln, kiln.product, kiln.ready(now), now));
    }

    /** Somebody who is about to set down one more furnace. Runs out by itself when nothing comes of it. */
    private record Permit(Cell site, int until, boolean carries) {}
    private static final int INSTALL = 1200;
    private final Map<Object, Permit> permits = new LinkedHashMap<>();

    /**
     * Pieces of this product that burn in the furnaces of the site. Finished ones are open work for whoever needs them,
     * and what a worker is on the way to counts as that worker's, so nothing is counted twice. Finished ones that nobody
     * may fetch right now, because somebody just failed to, are still there and still count.
     */
    int smelting(Cell site, String product, int now) {
        int n = 0;
        for (var kiln : kilns.values()) if (kiln.visitor == null && !kiln.lost() && kiln.site.equals(site) && product.equals(kiln.product))
            n += kiln.total() - (kiln.retry <= now && ripe(kiln, now) ? kiln.ready(now) : 0);
        return n;
    }

    /** Everything of this product that lies in the furnaces of the site, finished or not. */
    int holding(Cell site, String product) {
        return kilns.values().stream().filter(kiln -> !kiln.lost() && kiln.site.equals(site) && product.equals(kiln.product)).mapToInt(Kiln::total).sum();
    }

    /** What lies in the furnaces of the site, for the log: done, still burning, and where nobody got to it. */
    String fire(Cell site, int now) {
        var parts = new java.util.TreeMap<String, int[]>();
        for (var kiln : kilns.values()) if (kiln.site.equals(site) && kiln.total() > 0) {
            var part = parts.computeIfAbsent(kiln.product, product -> new int[3]);
            if (kiln.lost()) part[2] += kiln.total();
            else {
                part[0] += kiln.ready(now);
                part[1] += kiln.total() - kiln.ready(now);
            }
        }
        var line = new StringBuilder();
        parts.forEach((product, n) -> line.append(line.isEmpty() ? "" : " ").append(product).append(" done:").append(n[0])
                .append(" burning:").append(n[1]).append(" lost:").append(n[2]));
        return line.toString();
    }

    /** The nearest load worth collecting. Without a product any load counts, which makes room for the next one. */
    Kiln ripe(Cell site, String product, Cell from, int now) {
        return nearest(from, now, kiln -> ripe(kiln, now) && (kiln.site.equals(site) || kiln.forgotten(now))
                && (product == null || kiln.unseen || product.equals(kiln.product)));
    }

    /** The nearest empty furnace of the site. */
    Kiln free(Cell site, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && !kiln.loaded());
    }

    /**
     * Where one more furnace finds dry and level ground: at the one of the site with the most others round it, the nearest of those.
     * Not right here, where there is none. Compares the furnaces of the crews with each other once, for somebody who was just refused.
     */
    Kiln row(Cell site, Cell from) {
        var there = kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.lost()
                && Math.max(Math.abs(kiln.at.x() - from.x()), Math.abs(kiln.at.z() - from.z())) > WorkshopPause.AROUND + 1).toList();
        return there.stream().max(Comparator.comparingLong((Kiln kiln) -> there.stream().filter(other -> apart(other.at, kiln.at) <= ROW * ROW).count())
                .thenComparingDouble(kiln -> -apart(kiln.at, from))).orElse(null);
    }

    /** No use in walking on to this furnace: it is gone, or one that is nearer has room. */
    boolean better(Cell site, Cell from, Kiln than, int now) {
        var free = free(site, from, now);
        return kilns.get(than.at) != than || free != null && free != than && apart(free.at, from) < apart(than.at, from);
    }

    /** Empty furnaces of the site that somebody could fill now. */
    int empty(Cell site, int now) {
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.loaded() && kiln.visitor == null && kiln.retry <= now).count();
    }

    /** Those of them that nobody has touched for ten seconds. */
    int cold(Cell site, int now) {
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.loaded() && kiln.visitor == null && now - kiln.used >= COLD).count();
    }

    /** Whether a furnace of the site is done within the time of one coal, or somebody else is at one or brings one. */
    boolean soon(Cell site, Object worker, int now) {
        return permits.entrySet().stream().anyMatch(e -> !e.getKey().equals(worker) && e.getValue().site.equals(site) && e.getValue().until > now)
                || kilns.values().stream().anyMatch(kiln -> kiln.site.equals(site) && (kiln.visitor != null || kiln.retry <= now
                && kiln.since + SLACK + kiln.cooking * SmeltPlan.COOK_TICKS - now <= SmeltPlan.LEAST * SmeltPlan.COOK_TICKS));
    }

    private Kiln nearest(Cell from, int now, Predicate<Kiln> fits) {
        return kilns.values().stream().filter(kiln -> kiln.visitor == null && kiln.retry <= now && fits.test(kiln))
                .min(Comparator.comparingDouble(kiln -> apart(kiln.at, from))).orElse(null);
    }

    private static double apart(Cell a, Cell b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }

    int count(Cell site, int now) {
        kilns.values().removeIf(kiln -> kiln.visitor == null && !kiln.loaded() && now - kiln.used > KEEP);
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.lost()).count();
    }

    /**
     * One more furnace for this site, brought by this worker. Everybody asks before the first one stands, so the ones
     * on the way count. Asking again while on the way is fine.
     */
    boolean install(Cell site, Object worker, int most, int now) { return install(site, worker, most, now, false); }

    /**
     * @param carries the worker has the furnace in the pack. It does not wait for those who still have to make theirs, or the
     *                site stands without a fire while they look for stone. They are told so when they ask again
     */
    boolean install(Cell site, Object worker, int most, int now, boolean carries) {
        permits.values().removeIf(permit -> permit.until <= now);
        // The worker's own permit does not count against it. A teammate may have taken the furnace it brought.
        var mine = permits.remove(worker);
        long coming = permits.values().stream().filter(permit -> permit.site.equals(site) && (permit.carries || !carries)).count();
        if (count(site, now) + coming >= most || permits.size() >= LIMIT) return false;
        permits.put(worker, mine != null && mine.site.equals(site) && mine.carries == carries ? mine : new Permit(site, now + INSTALL, carries));
        return true;
    }

    /** This worker found another one. */
    void installed(Object worker) { permits.remove(worker); }

    /** The crew's new furnace stands. It belongs to the site that sent for it, and to none when nobody did. */
    void placed(Object worker, Cell at, Cell stance, int now) {
        var permit = permits.remove(worker);
        if (permit != null && permit.until > now) learn(at, permit.site, stance, false, now);
    }

    private final Map<Cell, Integer> stirred = new LinkedHashMap<>();

    /** Ticks since somebody last filled or emptied a furnace of the site, or since the site first asked. */
    int idle(Cell site, int now) {
        if (stirred.size() >= LIMIT && !stirred.containsKey(site)) stirred.remove(stirred.keySet().iterator().next());
        return now - stirred.computeIfAbsent(site, s -> now);
    }

    boolean known(Cell at) { return kilns.containsKey(at); }
    Kiln at(Cell at) { return kilns.get(at); }
    /** The site that uses this furnace, or null. */
    Cell site(Cell at) { return kilns.containsKey(at) ? kilns.get(at).site : null; }
    /** Whether a furnace belongs to this site and to no other: the last one to use it, or the one that set it down.
     * @param recorded the site it was set down for */
    boolean belongs(Cell at, Cell recorded, Cell site) {
        var user = site(at);
        return site.equals(user == null ? recorded : user);
    }
    /** Pieces in it that are not done yet. There is no use in going there. */
    boolean cooking(Cell at, int now) {
        var kiln = kilns.get(at);
        return kiln != null && !kiln.unseen && kiln.total() > kiln.ready(now);
    }
    /** Where somebody last stood and used it, or the recorded place when nobody has since. */
    Cell stance(Cell at, Cell recorded) { return kilns.containsKey(at) ? kilns.get(at).stance : recorded; }
    boolean visited(Cell at) { return kilns.containsKey(at) && kilns.get(at).visitor != null; }
    boolean loaded(Cell at) { return kilns.containsKey(at) && kilns.get(at).loaded(); }
    /** A fire says that somebody still smelts there. Not when the crew itself took the last piece out: then only the rest
     * of the coal burns, for up to 1,600 ticks, and nobody waits for that. */
    boolean smelts(Cell at, boolean lit) { return lit && !(kilns.containsKey(at) && kilns.get(at).cleared); }
    /** A site still uses this furnace. Nobody packs it up. Once the site has ended only a visitor or a load is in the way. */
    boolean keeps(Cell at, int now, Predicate<Cell> open) {
        var kiln = kilns.get(at);
        return kiln != null && (kiln.visitor != null || kiln.loaded() && !kiln.lost() || now - kiln.used <= KEEP && open.test(kiln.site));
    }

    /** A furnace of the crew that a worker of this site sees. {@code left} when it holds a load from before a restart. */
    Kiln learn(Cell at, Cell site, Cell stance, boolean left, int now) {
        var kiln = kilns.computeIfAbsent(at, Kiln::new);
        kiln.site = site;
        kiln.stance = stance;
        kiln.unseen = left;
        kiln.cleared = false;
        kiln.finished = kiln.cooking = 0;
        kiln.used = kiln.since = now;
        // The oldest empty furnace goes first. A full one is only forgotten when all of them are full.
        if (kilns.size() > LIMIT) kilns.remove(kilns.values().stream().filter(k -> k != kiln && k.visitor == null)
                .min(Comparator.comparing(Kiln::loaded).thenComparingInt(k -> k.used)).orElse(kiln).at);
        return kiln;
    }

    /** One worker at a time is on the way to a furnace. */
    boolean visit(Kiln kiln, Object worker) {
        if (kilns.get(kiln.at) != kiln || kiln.visitor != null && kiln.visitor != worker) return false;
        kiln.visitor = worker;
        return true;
    }

    /** False when the furnace was somebody else's all along. */
    boolean leave(Kiln kiln, Object worker) {
        if (kiln.visitor != worker) return false;
        kiln.visitor = null;
        return true;
    }

    /** What is in the furnace as the worker closes it. */
    void closed(Kiln kiln, String product, int finished, int cooking, Cell stance, int now) {
        kiln.unseen = false;
        kiln.taken = finished + cooking < kiln.total();
        kiln.product = product;
        kiln.finished = finished;
        kiln.cooking = cooking;
        kiln.cleared = finished + cooking == 0;
        kiln.stance = stance;
        kiln.since = kiln.used = now;
        kiln.retry = kiln.misses = 0;
        stirred.replace(kiln.site, now);
    }

    /**
     * Somebody could not get to it or use it. After a few times the crew counts on it no longer and smelts anew. A load
     * inside is still the crew's: on seed 1 two times sixteen stones were left in the fire for good. Somebody looks again
     * after a minute, and after two and three.
     */
    void missed(Kiln kiln, int now) {
        kiln.retry = now + RETRY;
        if (++kiln.misses < MISSES) return;
        if (kiln.loaded()) kiln.retry = now + KEEP / 2 * Math.min(3, kiln.misses - MISSES + 1);
        else forget(kiln);
    }

    /** Another player's things are in it. It is theirs until they are done, and the crew asks again later. */
    void taken(Kiln kiln, int now) {
        closed(kiln, null, 0, 0, kiln.stance, now);
        kiln.cleared = false;
        kiln.retry = now + KEEP / 2;
    }

    void forget(Kiln kiln) { kilns.remove(kiln.at, kiln); }
}
