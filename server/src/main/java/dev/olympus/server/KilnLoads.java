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
 * Server thread only. Every method goes through at most {@link #LIMIT} furnaces.
 */
final class KilnLoads {
    static final int LIMIT = 192;
    /** Ticks an empty furnace stays reserved for its site, and ticks after which a forgotten load is anybody's. */
    private static final int KEEP = 2400;
    /** Ticks until the crew walks to a furnace again that somebody could not use, and how often it tries. */
    private static final int RETRY = 200, MISSES = 3;
    /** A furnace starts with the tick after the fuel is in. */
    private static final int SLACK = 5;

    static final class Kiln {
        final Cell at;
        /** Where somebody stood and used it, and the way back to it. */
        private Cell site, stance;
        private String product;
        /** Pieces that nobody has seen since a restart. The crew has to open the furnace first. */
        private boolean unseen;
        private int finished, cooking, since, used, retry, misses;
        private Object visitor;

        private Kiln(Cell at) { this.at = at; }

        Cell stance() { return stance; }
        String product() { return product; }
        int total() { return finished + cooking; }
        boolean loaded() { return unseen || total() > 0; }
        int ready(int now) { return finished + Math.clamp((now - since - SLACK) / SmeltPlan.COOK_TICKS, 0, cooking); }

        /** Worth a walk: all of it, or a coal's worth of pieces that go into the wall one by one. */
        boolean ripe(int now) {
            return unseen || total() > 0 && (ready(now) == total() || ready(now) >= SmeltPlan.LEAST && product.equals("glass"));
        }
        /** Long since done, and its own site has no use for it. */
        private boolean forgotten(int now) { return loaded() && now - since > cooking * SmeltPlan.COOK_TICKS + KEEP; }
    }

    private final Map<Cell, Kiln> kilns = new LinkedHashMap<>();

    /** Somebody who is about to set down one more furnace. Runs out by itself when nothing comes of it. */
    private record Permit(Cell site, int until) {}
    private static final int INSTALL = 1200;
    private final Map<Object, Permit> permits = new LinkedHashMap<>();

    /**
     * Pieces of this product that burn in the furnaces of the site. Finished ones are open work for whoever needs them,
     * and what a worker is on the way to counts as that worker's, so nothing is counted twice. Finished ones that nobody
     * may fetch right now, because somebody just failed to, are still there and still count.
     */
    int smelting(Cell site, String product, int now) {
        int n = 0;
        for (var kiln : kilns.values()) if (kiln.visitor == null && kiln.site.equals(site) && product.equals(kiln.product))
            n += kiln.total() - (kiln.retry <= now && kiln.ripe(now) ? kiln.ready(now) : 0);
        return n;
    }

    /** Everything of this product that lies in the furnaces of the site, finished or not. */
    int holding(Cell site, String product) {
        return kilns.values().stream().filter(kiln -> kiln.site.equals(site) && product.equals(kiln.product)).mapToInt(Kiln::total).sum();
    }

    /** The nearest load worth collecting. Without a product any load counts, which makes room for the next one. */
    Kiln ripe(Cell site, String product, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.ripe(now) && (kiln.site.equals(site) || kiln.forgotten(now))
                && (product == null || kiln.unseen || product.equals(kiln.product)));
    }

    /** The nearest empty furnace of the site. */
    Kiln free(Cell site, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && !kiln.loaded());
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
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site)).count();
    }

    /**
     * One more furnace for this site, brought by this worker. Everybody asks before the first one stands, so the ones
     * on the way count. Asking again while on the way is fine.
     */
    boolean install(Cell site, Object worker, int most, int now) {
        permits.values().removeIf(permit -> permit.until <= now);
        // The worker's own permit does not count against it. A teammate may have taken the furnace it brought.
        var mine = permits.remove(worker);
        long coming = permits.values().stream().filter(permit -> permit.site.equals(site)).count();
        if (count(site, now) + coming >= most || permits.size() >= LIMIT) return false;
        permits.put(worker, mine != null && mine.site.equals(site) ? mine : new Permit(site, now + INSTALL));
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
    boolean visited(Cell at) { return kilns.containsKey(at) && kilns.get(at).visitor != null; }
    boolean loaded(Cell at) { return kilns.containsKey(at) && kilns.get(at).loaded(); }
    /** A site still uses this furnace. Nobody packs it up. Once the site has ended only a visitor or a load is in the way. */
    boolean keeps(Cell at, int now, Predicate<Cell> open) {
        var kiln = kilns.get(at);
        return kiln != null && (kiln.visitor != null || kiln.loaded() || now - kiln.used <= KEEP && open.test(kiln.site));
    }

    /** A furnace of the crew that a worker of this site sees. {@code left} when it holds a load from before a restart. */
    Kiln learn(Cell at, Cell site, Cell stance, boolean left, int now) {
        var kiln = kilns.computeIfAbsent(at, Kiln::new);
        kiln.site = site;
        kiln.stance = stance;
        kiln.unseen = left;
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
        kiln.product = product;
        kiln.finished = finished;
        kiln.cooking = cooking;
        kiln.stance = stance;
        kiln.since = kiln.used = now;
        kiln.retry = kiln.misses = 0;
        stirred.replace(kiln.site, now);
    }

    /** Somebody could not get to it or use it. After a few times the crew counts on it no longer and smelts anew. */
    void missed(Kiln kiln, int now) {
        kiln.retry = now + RETRY;
        if (++kiln.misses >= MISSES) forget(kiln);
    }

    /** Another player's things are in it. It is theirs until they are done, and the crew asks again later. */
    void taken(Kiln kiln, int now) {
        closed(kiln, null, 0, 0, kiln.stance, now);
        kiln.retry = now + KEEP / 2;
    }

    void forget(Kiln kiln) { kilns.remove(kiln.at, kiln); }
}
