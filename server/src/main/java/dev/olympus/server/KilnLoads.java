package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The furnaces that building crews fill and leave, and what is still in them. A load belongs to a site and not to the
 * worker who brought it: whoever needs the pieces next collects them. Nothing here looks into a furnace. The counts are
 * what the crew put in and saw at the last visit, and the clock tells how much of that must be done by now.
 * Server thread only. Every method goes through at most {@link #LIMIT} furnaces, {@link #row(Cell, int)} twice, and once more for each furnace with a few pieces
 * that a wall waits for. A site has fifteen at the most.
 */
final class KilnLoads {
    static final int LIMIT = 192;
    /** Ticks an empty furnace stays reserved for its site, and ticks after which a forgotten load is anybody's. */
    private static final int KEEP = 2400;
    /** Ticks until the crew walks to a furnace again that somebody could not use, and how often it tries. */
    private static final int RETRY = 200, MISSES = 3;
    /** The same for one with a load in it. At a lodge of the 26th three people went for seven panes behind a closed row, one after the other. */
    private static final int LOADED = 2;
    /** Ticks after which the log calls an empty furnace cold. */
    private static final int COLD = 200;
    /** Ticks for which a site has the furnaces beside a house without a word from it. */
    private static final int LENT = 200;
    /** Pieces that make one brick, how near the next furnace of a row stands, and ticks for which somebody is still at work on the row. */
    private static final int FEW = 4, ROW = 5;
    /** Ticks for a block of the way to a furnace, and the longest look ahead. */
    private static final int PACE = 4, AHEAD = 200;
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
        private int finished, cooking, since, used, retry, misses;
        /** When the piece went in that was on top at the last visit. Its 200 ticks do not begin anew because somebody opened the furnace. */
        private int begun;
        /** Those of the raw pieces that the wood in the furnace is enough for. The others lie there until somebody brings some. */
        private int lit;
        /** What burns or burnt in it. As long as some lies in the slot, only more of the same goes on top. */
        private String wood;
        private int slot;
        private Object visitor;
        /** The building site that gets what is in it, see {@link #lend}, and until when that holds. */
        private Cell to;
        private int until;
        /** Filled beside a house for the next one. */
        private boolean kept;

        private Kiln(Cell at) { this.at = at; }

        Cell stance() { return stance; }
        String product() { return product; }
        int total() { return finished + cooking; }
        boolean loaded() { return unseen || total() > 0; }
        boolean unseen() { return unseen; }
        /** Nobody got to it several times over. What is in it covers no need until somebody has it. */
        private boolean lost() { return misses >= tries(); }
        private int tries() { return loaded() ? LOADED : MISSES; }
        int ready(int now) { return finished + Math.clamp((now - begun - SLACK) / SmeltPlan.COOK_TICKS, 0, lit); }
        /** Raw pieces that still want wood. */
        int cold() { return cooking - lit; }
        /** So many of those seen in it at the last visit had wood under them. */
        int fuelled() { return finished + lit; }
        /** What had wood under it is through, so the slot is empty and takes any. */
        private boolean out(int now) { return now - begun >= (lit == 0 ? 0 : SLACK + lit * SmeltPlan.COOK_TICKS); }
        /** The only fuel that it takes now, or null when any will do. */
        String takes(int now) { return now > slot ? null : wood; }
        /** @param until the last tick at which some of it lies in the slot */
        void burns(String fuel, int until) {
            wood = fuel;
            slot = until;
        }
        /** What it last burnt, or null when nobody has seen it. */
        String wood() { return wood; }
        /** Raw pieces in it, with wood under them or not. */
        int raw(int now) { return total() - ready(now); }

        /** Long since done, and its own site has no use for it. */
        private boolean forgotten(int now) { return !kept && loaded() && now - since > cooking * SmeltPlan.COOK_TICKS + KEEP; }
    }

    private final Map<Cell, Kiln> kilns = new LinkedHashMap<>();
    /** @param open pieces that the open cells of a site wait for, @param rest those that the whole house still puts into the fire,
     * @param more what one more furnace is worth making for */
    private record Wish(Map<String, Integer> open, Map<String, Integer> rest, java.util.Set<String> more) {}
    private final Map<Cell, Wish> hurries = new LinkedHashMap<>();
    /** So many panes are worth a walk of their own, by site. */
    private final Map<Cell, Integer> panes = new LinkedHashMap<>();
    /** @param unlit products that the house has enough of without what lies unlit in its furnaces, @param done those that the packs alone have enough of */
    private record Plenty(java.util.Set<String> unlit, java.util.Set<String> done) {}
    private final Map<Cell, Plenty> plenty = new LinkedHashMap<>();

    /**
     * Asked anew every second.
     * @param open blocks could be laid right now if so many of these were out of the fire
     * @param rest so many of them the house still puts into the fire
     * @param more the house still takes these, and fewer furnaces stand than it is worth
     */
    void hurry(Cell site, Map<String, Integer> open, Map<String, Integer> rest, java.util.Set<String> more) {
        hurries.remove(site);
        if (open.isEmpty() && more.isEmpty()) return;
        hurries.put(site, new Wish(open, rest, more));
        if (hurries.size() > LIMIT) hurries.remove(hurries.keySet().iterator().next());
    }

    private static final Wish NOTHING = new Wish(Map.of(), Map.of(), java.util.Set.of());

    /** The wall stands still for it. */
    boolean waits(Cell site, String product) { return product != null && hurries.getOrDefault(site, NOTHING).open.containsKey(product); }

    /** All that the wall stands still for: stones first since bricks hold up the rest, and then what most of the open cells take. */
    List<String> waits(Cell site) {
        return hurries.getOrDefault(site, NOTHING).open.entrySet().stream().sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> !e.getKey().equals("stone"))
                .thenComparing(e -> -e.getValue()).thenComparing(Map.Entry::getKey)).map(Map.Entry::getKey).toList();
    }

    /** The wall does not wait for what this furnace makes. Null for somebody who only goes to the stores of the house. */
    boolean idles(Cell site, SupplyPlan.Load load) { return load != null && load.work() == SupplyPlan.Work.SMELT && !waits(site, load.item()); }

    /** It goes into the fire before the next block is laid. */
    boolean hurried(Cell site, String product) { return product != null && (waits(site, product) || hurries.getOrDefault(site, NOTHING).more.contains(product)); }

    /**
     * What somebody at the furnaces works for: what the wall waits for out of the fire, see {@link #waits(Cell)}, and then what one more
     * furnace is worth making for. The wall waits for no stones as long as enough of them burn, and that is told anew every second: at r7-n50a somebody set down four
     * furnaces for panes in such a moment and went off with 24 stones, and three of them stood empty for 250 ticks. Whoever has stones goes on with those.
     * @param stones whether the pack holds some
     */
    String first(Cell site, boolean stones) {
        if (stones && hurried(site, "stone")) return "stone";
        return waits(site).stream().findFirst().orElse(hurried(site, "stone") ? "stone" : null);
    }

    /**
     * Whether so many pieces are worth taking out while the others still burn. Bricks take four stones each, and an odd one would
     * be left over in the pack. That is no reason to let the wall wait: seventy-three stones lay done in the furnaces of a cottage
     * that stood for want of fifty-seven.
     */
    boolean early(Cell site, String product, int done) {
        return done >= SmeltPlan.LEAST && (product.equals("glass") || waits(site, product));
    }
    /**
     * The same for somebody at one furnace. A brick is worth it as long as the wall waits, out of this one, out of the next ones in the
     * row or with what is in the pack already. At three lodges of the 25th the first sixteen stones were done 650 to 770 ticks before
     * somebody had them: those furnaces stood alone, and nobody came before eight were through.
     * @param own pieces of this product in the pack
     */
    boolean early(Kiln kiln, String product, int done, int own, int now) {
        return early(kiln.site, product, done) || done > 0 && waits(kiln.site, product) && own + done + beside(kiln, product, now) >= Math.max(FEW, turn(kiln.site, product));
    }

    /** What is done in the furnaces round this one. One walk is for all of them. */
    private int beside(Kiln kiln, String product, int now) {
        return kilns.values().stream().filter(other -> other != kiln && !held(other) && other.retry <= now && other.site.equals(kiln.site)
                && product.equals(other.product) && apart(other.at, kiln.at) <= ROW * ROW).mapToInt(other -> other.ready(now)).sum();
    }

    /** The same for somebody who has none of it in the pack yet. */
    boolean ripe(Kiln kiln, int now) { return ripe(kiln, 0, now); }

    /** Worth a walk: all of it, or a brick's worth of pieces that somebody can use at once. */
    private boolean ripe(Kiln kiln, int own, int now) {
        if (kiln.unseen) return true;
        if (kiln.ready(now) > 0 && "glass".equals(kiln.product) && panes.containsKey(kiln.site)) return load(kiln, panes.get(kiln.site), now);
        return kiln.ready(now) > 0 && (kiln.ready(now) == kiln.fuelled() || early(kiln, kiln.product, kiln.ready(now), own, now));
    }

    /**
     * Panes hold up nothing but the pane above them, so they come by the load, out of all the furnaces round this one. In the middle of eight lodges of
     * the 26th 228 walks brought 374 panes. Nobody goes for them alone as long as the wall waits for bricks and stones burn: whoever fetches those has
     * the panes beside them on the same round. When no more panes burn, the few that are done are all that there is.
     */
    private boolean load(Kiln kiln, int most, int now) {
        if (waits(kiln.site, "stone") && burns(kiln.site, "stone", now)) return false;
        return kiln.ready(now) + beside(kiln, kiln.product, now) >= most || !burns(kiln.site, kiln.product, now);
    }

    /** All glass of these houses goes into panes, by site. */
    private final java.util.Set<Cell> paned = new java.util.LinkedHashSet<>();

    void paned(Cell site, boolean only) {
        paned.remove(site);
        if (only) paned.add(site);
        if (paned.size() > LIMIT) paned.remove(paned.iterator().next());
    }

    /** So many pieces go into one turn at the bench. Somebody without anything to do took three of six pieces of glass along and went for wood. The other three
     * came into another pack, and the windows of that house were never made.
     * @param product what somebody has found in the furnace. After a restart the list does not know it yet */
    private int turn(Cell site, String product) {
        return SmeltPlan.whole(product) ? FEW : "glass".equals(product) && paned.contains(site) ? SmeltPlan.product("glass_pane").in() : 1;
    }

    /** Some of it is still over a fire. */
    private boolean burns(Cell site, String product, int now) {
        return kilns.values().stream().anyMatch(kiln -> !kiln.lost() && kiln.site.equals(site) && product.equals(kiln.product)
                && kiln.fuelled() > kiln.ready(now));
    }

    /** @param due panes that the house still gets out of the fire, @param late it is nearly done, and each of them counts */
    void panes(Cell site, int due, boolean late) {
        panes.remove(site);
        if (late) return;
        panes.put(site, Math.clamp(due, 1, SmeltPlan.LEAST));
        if (panes.size() > LIMIT) panes.remove(panes.keySet().iterator().next());
    }

    /**
     * When somebody who leaves now gets there, so that the walk is over when the pieces are done and does not only begin then. Counted
     * shorter than it is, so that nobody stands in front of a furnace and waits.
     */
    private static int there(Cell from, Kiln kiln, int now) { return now + Math.min(AHEAD, (int) (PACE * Math.sqrt(apart(from, kiln.at)))); }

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
        for (var kiln : kilns.values()) if (!held(kiln) && !kiln.lost() && kiln.site.equals(site) && product.equals(kiln.product))
            n += kiln.total() - (kiln.retry <= now && ripe(kiln, 0, now) ? kiln.ready(now) : 0);
            else if (!kiln.lost() && site.equals(kiln.to) && product.equals(kiln.product)) n += kiln.total();
        return n;
    }

    /** Everything of this product that lies in the furnaces of the site, finished or not. */
    int holding(Cell site, String product) {
        return holding(site).getOrDefault(product, 0);
    }

    /** The same for each product. A house takes smooth sandstone and clay bricks as well, and what burns of those counted for nothing: the crew fetched it once more. */
    Map<String, Integer> holding(Cell site) {
        var pieces = new java.util.HashMap<String, Integer>();
        for (var kiln : kilns.values()) if (!kiln.lost() && (kiln.site.equals(site) || site.equals(kiln.to)) && kiln.product != null && kiln.total() > 0) pieces.merge(kiln.product, kiln.total(), Integer::sum);
        return pieces;
    }

    /**
     * What burnt or still burns beside a house is for a building site close by, as much of it as that lacks. Its crew counts it like what burns at the site, and one of
     * them fetches all of it, see {@link HearthRun}. They pass those furnaces for anything else. Said anew all the time while the house is being built. What is left
     * after that is for the next one. One that nobody has looked into since a restart is worth the way as long as anything is lacking, and counts for nothing until then.
     * @param need pieces of each product that the site has in no pack
     */
    void lend(Cell home, Cell site, Map<String, Integer> need, int now) {
        var left = new HashMap<>(need);
        for (var kiln : kilns.values()) {
            if (!kiln.site.equals(home) || kiln.to != null && !kiln.to.equals(site) && kiln.until > now) continue;
            kiln.kept = true;
            boolean takes = !kiln.lost() && (kiln.unseen ? left.values().stream().anyMatch(n -> n > 0) : kiln.total() > 0 && left.getOrDefault(kiln.product, 0) > 0);
            kiln.to = takes ? site : null;
            kiln.until = now + LENT;
            if (takes && !kiln.unseen) left.merge(kiln.product, -kiln.total(), Integer::sum);
        }
    }

    /** What burns in it is for the next house, and nobody clears it away meanwhile. */
    void keep(Kiln kiln) { kiln.kept = true; }

    /** The furnaces beside houses that burn for this site, in the order of the shortest way past those of the nearest house. Nobody is at one of these. */
    List<Kiln> lent(Cell site, Cell from, int now) {
        var there = kilns.values().stream().filter(kiln -> site.equals(kiln.to) && !kiln.lost() && kiln.loaded() && !held(kiln) && kiln.retry <= now).toList();
        var nearest = there.stream().min(Comparator.comparingDouble(kiln -> apart(kiln.at, from))).orElse(null);
        if (nearest == null) return List.of();
        var row = there.stream().filter(kiln -> kiln.site.equals(nearest.site)).toList();
        return row.stream().sorted(sweep(from, row)).toList();
    }

    /** What lies in the furnaces of the site, for the log: done, still burning, and where nobody got to it. */
    String fire(Cell site, int now) {
        var parts = new java.util.TreeMap<String, int[]>();
        for (var kiln : kilns.values()) if (kiln.site.equals(site) && kiln.total() > 0) {
            var part = parts.computeIfAbsent(kiln.product, product -> new int[4]);
            if (kiln.lost()) part[2] += kiln.total();
            else {
                part[0] += kiln.ready(now);
                part[1] += kiln.fuelled() - kiln.ready(now);
                part[3] += kiln.cold();
            }
        }
        var line = new StringBuilder();
        parts.forEach((product, n) -> line.append(line.isEmpty() ? "" : " ").append(product).append(" done:").append(n[0])
                .append(" burning:").append(n[1]).append(" lost:").append(n[2])
                .append(n[3] == 0 ? "" : " unlit:" + n[3]));
        return line.toString();
    }

    /** The furnaces of the site at a glance, for the log. */
    FireLog.Row row(Cell site, int now) {
        int standing = 0, burning = 0, done = 0;
        for (var kiln : kilns.values()) if (kiln.site.equals(site) && !kiln.lost()) {
            standing++;
            if (kiln.fuelled() > kiln.ready(now)) burning++;
            else if (kiln.loaded()) done++;
        }
        return new FireLog.Row(standing, burning, done, empty(site, now), cold(site));
    }

    /** Pieces that are done in the furnaces of a site, and whether others still burn there. */
    record Ready(int done, boolean burns) {}

    Ready ready(Cell site, int now) {
        int done = 0;
        boolean burns = false;
        for (var kiln : kilns.values()) if (kiln.site.equals(site) && !kiln.lost() && !kiln.unseen) {
            done += kiln.ready(now);
            burns |= kiln.fuelled() > kiln.ready(now);
        }
        return new Ready(done, burns);
    }

    /** The nearest load worth collecting. Without a product any load counts, which makes room for the next one. */
    Kiln ripe(Cell site, String product, Cell from, int now) { return ripe(site, product, from, 0, now); }

    /** @param own finished pieces of the product in the pack */
    Kiln ripe(Cell site, String product, Cell from, int own, int now) {
        return nearest(from, now, kiln -> ripe(kiln, own, there(from, kiln, now)) && (kiln.site.equals(site) || kiln.forgotten(now))
                && (product == null || kiln.unseen || product.equals(kiln.product)));
    }

    /**
     * The next furnace a few steps on in which something is done, whatever that is and whether or not it was worth a walk by itself. At a lodge of the
     * 26th sixteen pieces lay done in eleven furnaces when somebody came. They took three out of one or two and left the others, and the next one came
     * for those a hundred ticks later.
     * <p>Stones make bricks by fours. One that still burns is left alone when its stones make no further brick out of those in the pack and in the rest of
     * the row, and glass for panes goes by sixes. It counts as been to then, so that the next ones are asked without it and no more than three stay behind. Whoever is sent to one takes
     * what is done there, see {@link KilnMenu#row}. One look at each furnace of the site.
     * @param seen those that this builder has been to on the same round, and those left alone, @param round the round stays this close to it
     */
    Kiln along(Cell site, java.util.Set<Cell> seen, Map<String, Integer> pack, Cell from, Cell round, int now) { return along(site, seen, pack, from, round, false, kiln -> true, now); }

    /** @param sweep all of them on one way past the row, see {@link #sweep}, and not a few on the way to the next block
     * @param fits the pack has room for what is done in it. One without is passed, and the round goes on with the others */
    Kiln along(Cell site, java.util.Set<Cell> seen, Map<String, Integer> pack, Cell from, Cell round, boolean sweep, Predicate<Kiln> fits, int now) {
        var row = kilns.values().stream().filter(kiln -> !held(kiln) && kiln.retry <= now && kiln.site.equals(site) && !kiln.unseen && !kiln.lost()
                        && kiln.ready(now) > 0 && !carried(site, kiln.product) && close(kiln, round) && !seen.contains(kiln.at) && fits.test(kiln)).toList();
        row = row.stream().sorted(sweep ? sweep(from, row) : Comparator.comparingDouble(kiln -> apart(kiln.at, from))).toList();
        var there = new HashMap<>(pack);
        for (var kiln : row) there.merge(kiln.product, kiln.ready(now), Integer::sum);
        for (var kiln : row) {
            int all = there.get(kiln.product), without = all - kiln.ready(now), turn = turn(site, kiln.product);
            if (kiln.ready(now) == kiln.fuelled() || all / turn > without / turn) return kiln;
            seen.add(kiln.at);
            there.put(kiln.product, without);
        }
        return null;
    }

    /**
     * The shortest way past all of these: over to the nearer end of the row and then along it. From one to the next nearest it went to and fro, 374 blocks up
     * to the 600th block at six lodges of the 26th, and one way past the same furnaces was 234.
     */
    static Comparator<Kiln> sweep(Cell from, java.util.Collection<Kiln> row) {
        var x = row.stream().mapToInt(kiln -> kiln.at.x()).summaryStatistics();
        var z = row.stream().mapToInt(kiln -> kiln.at.z()).summaryStatistics();
        boolean wide = (long) x.getMax() - x.getMin() >= (long) z.getMax() - z.getMin();
        var span = wide ? x : z;
        int at = wide ? from.x() : from.z();
        int end = Math.abs((long) at - span.getMin()) <= Math.abs((long) span.getMax() - at) ? span.getMin() : span.getMax();
        return Comparator.comparingInt((Kiln kiln) -> Math.abs((wide ? kiln.at.x() : kiln.at.z()) - end)).thenComparingDouble(kiln -> apart(kiln.at, from));
    }

    boolean close(Kiln kiln, Cell round) { return apart(kiln.at, round) <= ROW * ROW; }

    /** Ticks for which somebody at the furnaces is expected to get to one that is done, before anybody else sets out for it. */
    private static final int LEFT = 100;

    /** What is done in it was worth a walk a while ago, or its raw pieces have lain without wood for so long, and nobody has come. */
    boolean lies(Kiln kiln, int now) { return kiln.unseen || now - kiln.since > LEFT && (kiln.cold() > 0 || ripe(kiln, 0, now - LEFT)); }

    /** The wall stands still for what is in this pack, and that is enough for a while. It goes there before the rest of the row is empty. */
    boolean owed(Cell site, Map<String, Integer> pack) {
        return hurries.getOrDefault(site, NOTHING).open.keySet().stream().anyMatch(product -> pack.getOrDefault(product, 0) >= SmeltPlan.LEAST);
    }

    /** Blocks from which the arm gets to a furnace without a walk. */
    private static final int ARM = 4;

    /**
     * Whoever has a coal's worth of raw pieces puts those in before they walk to another furnace for what is done there. The bricks lie there as well a
     * hundred ticks later, and anybody can fetch them. What lies within reach comes out first.
     * @param ripe the furnace with finished pieces, @param load raw pieces that still have to burn, @param pays one more furnace comes out of the same pack
     * @param share the most that goes into one furnace now
     */
    boolean fillsFirst(Cell site, String product, Kiln ripe, Cell from, int load, boolean pays, int share, int now) {
        return load >= SmeltPlan.LEAST && hurried(site, product) && apart(ripe.at, from) > ARM * ARM
                && (pays || free(site, from, now) != null || adds(site, product, Math.min(SmeltPlan.LEAST, share), now) != null);
    }

    /** The nearest furnace of the site in which everything is done, whatever it is. It is empty after one visit. */
    Kiln done(Cell site, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && !kiln.unseen && kiln.total() > 0 && kiln.raw(now) == 0);
    }

    /**
     * The nearest furnace in which nothing burns, with raw pieces of something else that the house has enough of. Nobody puts wood under those any more, and
     * nobody clears them out before the house is done. At a house in the lake 61 stones lay unlit in eight of seventeen furnaces. The panes went one by one
     * through the five others, for 2,700 ticks, and the wall had stood since the first of them.
     */
    Kiln stale(Cell site, String product, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && !kiln.unseen && kiln.cold() > 0 && kiln.out(now) && !product.equals(kiln.product) && spare(site, kiln.product));
    }

    /** The nearest one that nobody has looked into since a restart. */
    Kiln unseen(Cell site, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && kiln.unseen);
    }

    /** The nearest empty furnace of the site. */
    Kiln free(Cell site, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && !kiln.loaded());
    }

    /** The nearest furnace of the site with raw pieces in it that nobody has put wood under, and that takes wood out of this pack now. One or two
     * on top of a fire are not worth a walk before that is through. */
    Kiln dark(Cell site, Predicate<String> has, Cell from, int now) {
        return nearest(from, now, kiln -> kiln.site.equals(site) && (kiln.cold() >= FEW || kiln.cold() > 0 && kiln.out(now)) && !spare(site, kiln.product) && (kiln.takes(now) == null || has.test(kiln.takes(now))));
    }

    /**
     * Raw pieces that one furnace of the site gets at most, so that all of them are through at the same time: what is still to come fills up those
     * that have the least left, whatever burns in them. At a lodge of the 25th the last sand went on top of what burned in five furnaces, up to
     * sixteen in each. From 7,800 on ten and more stood empty, and the house waited for its panes until 9,700.
     * @param open pieces of this product that still have to go in
     */
    int share(Cell site, String product, int open, int now) {
        int[] left = kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.lost() && !kiln.unseen).mapToInt(kiln -> kiln.raw(now)).sorted().toArray();
        int share = Integer.MAX_VALUE, sum = Math.max(1, open), unit = SmeltPlan.whole(product) ? FEW : 1;
        for (int i = 0; i < left.length; i++) share = Math.min(share, Math.ceilDiv(sum += left[i], i + 1));
        return Math.ceilDiv(Math.min(share, SmeltPlan.STACK), unit) * unit;
    }

    /** The one with the fewest pieces of the same kind in it, that has room for more. {@code most} is how many raw ones may lie in it. Beyond a coal's
     * worth nobody walks there for less than four, and stones go in by fours anyway. */
    Kiln adds(Cell site, String product, int most, int now) {
        return kilns.values().stream().filter(kiln -> !held(kiln) && kiln.retry <= now && !kiln.unseen && kiln.site.equals(site) && product.equals(kiln.product)
                && kiln.raw(now) > 0 && kiln.raw(now) < most && (kiln.raw(now) < SmeltPlan.LEAST && !SmeltPlan.whole(product) || kiln.raw(now) + FEW <= most)).min(Comparator.comparingInt(kiln -> kiln.raw(now))).orElse(null);
    }

    /**
     * This product leaves the furnaces to the stones, since bricks hold up the rest: the wall waits for those too, and some lie at the site.
     * What burns goes by the open cells. As long as fewer stones are in the fire than those take, nothing else goes in, and then the open
     * cells of this one have their turn. After that the rest of the stones comes first, and sand fills the furnaces that they leave. At a
     * lodge of the 25th a third of the first loads was sand, for four windows, and 56 bricks could have been laid.
     * Nobody keeps a furnace for stones that do not come: when one has stood empty for ten seconds, whatever is there goes in.
     * @param stones in the packs at the site
     */
    boolean gives(Cell site, String product, int stones, int now) {
        if (product.equals("stone") || stones < FEW || !waits(site, "stone") || cold(site, now) > 0) return false;
        var wish = hurries.getOrDefault(site, NOTHING);
        if (holding(site, "stone") < wish.open.getOrDefault("stone", 0)) return true;
        return holding(site, product) >= wish.open.getOrDefault(product, 0) && wish.rest.getOrDefault("stone", 0) > 0;
    }

    /** Raw pieces in the furnaces of the site that nobody has put wood under. */
    int cold(Cell site) { return cold(site, null); }

    /** The same for one product, or for all with null. */
    int cold(Cell site, String product) {
        return kilns.values().stream().filter(kiln -> !kiln.lost() && kiln.site.equals(site) && (product == null || product.equals(kiln.product))).mapToInt(Kiln::cold).sum();
    }

    /**
     * What the house has enough of, asked anew every second. Without what lies there unlit: nobody spends wood on that, and whoever clears the furnaces takes
     * it back. The finished ones still go to the wall then, they are part of that enough. They only stay when the packs have it all without them. At a lodge
     * of the 26th everybody passed them from the first moment on, one furnace a visit, and 14 stones lay done when the next one was sent.
     * @param need so many of each product the wall still takes, @param packs so many the crew carries. One look at each product in the furnaces of the site
     */
    void counts(Cell site, Map<String, Integer> need, Map<String, Integer> packs) {
        plenty.remove(site);
        var unlit = new java.util.HashSet<String>();
        var done = new java.util.HashSet<String>();
        holding(site).forEach((product, all) -> {
            int cold = cold(site, product), left = need.getOrDefault(product, 0) - packs.getOrDefault(product, 0);
            if (left <= 0) done.add(product);
            if (cold > 0 && left <= all - cold) unlit.add(product);
        });
        if (unlit.isEmpty() && done.isEmpty()) return;
        plenty.put(site, new Plenty(unlit, done));
        if (plenty.size() > LIMIT) plenty.remove(plenty.keySet().iterator().next());
    }

    private static final Plenty NONE = new Plenty(java.util.Set.of(), java.util.Set.of());
    private boolean spare(Cell site, String product) { return product != null && plenty.getOrDefault(site, NONE).unlit.contains(product); }
    private boolean carried(Cell site, String product) { return product != null && plenty.getOrDefault(site, NONE).done.contains(product); }

    /** For the log: what lies done round this place and nobody is on the way to, pieces and furnaces. Empty when nothing does. */
    String passed(Cell site, Cell round, int now) {
        var parts = new java.util.TreeMap<String, int[]>();
        for (var kiln : kilns.values()) if (!held(kiln) && kiln.site.equals(site) && !kiln.unseen && !kiln.lost() && kiln.ready(now) > 0 && close(kiln, round)) {
            var part = parts.computeIfAbsent(kiln.product, product -> new int[2]);
            part[0] += kiln.ready(now);
            part[1]++;
        }
        var line = new StringBuilder();
        parts.forEach((product, n) -> line.append(line.isEmpty() ? "" : " ").append(product).append(':').append(n[0]).append('/').append(n[1])
                .append(carried(site, product) ? " enough in the packs" : spare(site, product) ? " enough with these" : ""));
        return line.toString();
    }

    /** Pieces without wood that the house still takes. */
    int due(Cell site) {
        return kilns.values().stream().filter(kiln -> !kiln.lost() && kiln.site.equals(site) && !spare(site, kiln.product)).mapToInt(Kiln::cold).sum();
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

    /** Where somebody stood last in front of the nearest furnace of the site, or null. */
    Cell front(Cell site, Cell from) {
        return kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.lost() && kiln.stance != null)
                .min(Comparator.comparingDouble(kiln -> apart(kiln.stance, from))).map(Kiln::stance).orElse(null);
    }

    /** A furnace of the site stands within so many blocks of here. */
    boolean beside(Cell site, Cell from, int blocks) {
        return kilns.values().stream().anyMatch(kiln -> kiln.site.equals(site) && !kiln.lost() && apart(kiln.at, from) <= (double) blocks * blocks);
    }

    /** The furnaces of the crews so many blocks round here, to the sides and up and down. */
    java.util.List<Cell> around(Cell at, int reach, int rise) {
        return kilns.values().stream().filter(kiln -> !kiln.lost() && Math.abs(kiln.at.x() - at.x()) <= reach && Math.abs(kiln.at.z() - at.z()) <= reach
                && Math.abs(kiln.at.y() - at.y()) <= rise).map(kiln -> kiln.at).toList();
    }

    /** The same to the sides alone, whatever the height. */
    boolean next(Cell site, Cell from, int blocks) {
        return kilns.values().stream().anyMatch(kiln -> kiln.site.equals(site) && !kiln.lost() && Math.hypot(kiln.at.x() - from.x(), kiln.at.z() - from.z()) <= blocks);
    }

    /** Blocks from here by way of that place to the nearest furnace of the site, and to the place alone while there is none. */
    double by(Cell site, Cell from, Cell place) {
        return Math.sqrt(apart(from, place)) + Math.sqrt(kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.lost())
                .mapToDouble(kiln -> apart(place, kiln.at)).min().orElse(0));
    }

    /** No use in walking on to this furnace: it is gone, or one that is nearer has room. */
    boolean better(Cell site, Cell from, Kiln than, int now) {
        var free = free(site, from, now);
        return kilns.get(than.at) != than || free != null && free != than && apart(free.at, from) < apart(than.at, from);
    }

    /** Empty furnaces of the site that somebody could fill now. */
    int empty(Cell site, int now) {
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.loaded() && !held(kiln) && kiln.retry <= now).count();
    }

    /** Those of them that nobody has touched for ten seconds. */
    int cold(Cell site, int now) {
        return (int) kilns.values().stream().filter(kiln -> kiln.site.equals(site) && !kiln.loaded() && !held(kiln) && now - kiln.used >= COLD).count();
    }

    /** Whether a furnace of the site is done within the time of one coal, or somebody else is at one or brings one. */
    boolean soon(Cell site, Object worker, int now) {
        return permits.entrySet().stream().anyMatch(e -> !e.getKey().equals(worker) && e.getValue().site.equals(site) && e.getValue().until > now)
                || kilns.values().stream().anyMatch(kiln -> kiln.site.equals(site) && (held(kiln) || kiln.retry <= now && kiln.cold() == 0
                && kiln.begun + SLACK + kiln.cooking * SmeltPlan.COOK_TICKS - now <= SmeltPlan.LEAST * SmeltPlan.COOK_TICKS));
    }

    private Kiln nearest(Cell from, int now, Predicate<Kiln> fits) {
        return kilns.values().stream().filter(kiln -> !held(kiln) && kiln.retry <= now && fits.test(kiln))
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
        if (full(site, worker, most, now, carries)) return false;
        permits.put(worker, mine != null && mine.site.equals(site) && mine.carries == carries ? mine : new Permit(site, now + INSTALL, carries));
        return true;
    }

    /**
     * Whether nobody else may bring one just now, for whoever has one in the pack. Asks for no place. At a lodge of the 26th five in turn were sent to set theirs
     * down, asked for the place, got none, and were sent again two ticks later, 91 times.
     */
    boolean full(Cell site, Object worker, int most, int now) { return full(site, worker, most, now, true); }

    private boolean full(Cell site, Object worker, int most, int now, boolean carries) {
        var others = permits.entrySet().stream().filter(e -> !e.getKey().equals(worker) && e.getValue().until > now).map(Map.Entry::getValue).toList();
        return count(site, now) + others.stream().filter(permit -> permit.site.equals(site) && (permit.carries || !carries)).count() >= most || others.size() >= LIMIT;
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

    /** Where the row of a site is to stand, see {@link KilnGround}. {@code at} is null when there was no such place then. */
    private record Ground(Cell at, Cell from, int since) {}
    private final Map<Cell, Ground> grounds = new LinkedHashMap<>();
    /** Ticks until somebody looks again, when the crew has not seen a good place. */
    static final int LOOK = 200;
    /** The same for somebody who stands so many blocks from there and has seen another side of the house on the way. So one search in 40 ticks at most. */
    static final int ELSEWHERE = 40, OFF = 8;

    /** Where the row of a site begins, or null as long as nobody has chosen a place. */
    Cell ground(Cell site) { return grounds.get(site) instanceof Ground ground ? ground.at : null; }

    /** Asks for a place the first time, and again every ten seconds as long as there is none, sooner from another side. */
    Cell ground(Cell site, Cell from, int now, java.util.function.Supplier<Cell> choose) {
        var ground = grounds.get(site);
        if (ground == null || ground.at == null && now - ground.since >= (apart(ground.from, from) > OFF * OFF ? ELSEWHERE : LOOK)) {
            grounds.put(site, ground = new Ground(choose.get(), from, now));
            if (grounds.size() > LIMIT) grounds.remove(grounds.keySet().iterator().next());
        }
        return ground.at;
    }

    boolean known(Cell at) { return kilns.containsKey(at); }

    /**
     * Something set down here stands where people stand at a furnace of the crew. At a lodge of the 25th eighteen stones lay done for 4,800 ticks
     * in one that others had been set down round, and four people went there in vain.
     */
    boolean shuts(Cell at) {
        return kilns.values().stream().anyMatch(kiln -> kiln.stance != null && kiln.stance.x() == at.x() && kiln.stance.z() == at.z()
                && at.y() - kiln.stance.y() >= 0 && at.y() - kiln.stance.y() <= 1);
    }
    Kiln at(Cell at) { return kilns.get(at); }
    /** The site that uses this furnace, or null. */
    Cell site(Cell at) { return kilns.containsKey(at) ? kilns.get(at).site : null; }
    /** Whether a furnace belongs to this site and to no other: the last one to use it, or the one that set it down.
     * @param recorded the site it was set down for */
    boolean belongs(Cell at, Cell recorded, Cell site) {
        var user = site(at);
        return site.equals(user == null ? recorded : user);
    }
    /** Pieces in it that the fire has not finished yet. There is no use in going there. Those without wood never get done: four of
     * them held a finished lodge of the 25th open for 1,600 ticks. */
    boolean cooking(Cell at, int now) {
        var kiln = kilns.get(at);
        return kiln != null && !kiln.unseen && kiln.fuelled() > kiln.ready(now);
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
        kiln.to = null;
        kiln.kept = false;
        kiln.stance = stance;
        kiln.unseen = left;
        kiln.cleared = false;
        kiln.finished = kiln.cooking = kiln.lit = kiln.slot = 0;
        kiln.used = kiln.since = kiln.begun = now;
        // The oldest empty furnace goes first. A full one is only forgotten when all of them are full.
        if (kilns.size() > LIMIT) kilns.remove(kilns.values().stream().filter(k -> k != kiln && k.visitor == null)
                .min(Comparator.comparing(Kiln::loaded).thenComparingInt(k -> k.used)).orElse(kiln).at);
        return kiln;
    }

    /**
     * One beside a house from before a restart, see {@link Hearth}. The crew knows where it stands and not what is in it. In a saved village 184 stones lay done in six of
     * them when a house was ordered. Nobody went there for 1,500 ticks, and then somebody cleared the row away.
     */
    void recall(Cell at, Cell home, Cell stance, int now) {
        if (!known(at)) learn(at, home, stance, true, now).kept = true;
    }

    /** Somebody on the way to a furnace. */
    interface Visitor {
        /** It gets no nearer, see {@link FireWay}. Then the furnace is for whoever gets there. */
        boolean stalls();
    }

    private static boolean held(Kiln kiln) { return kiln.visitor != null && !(kiln.visitor instanceof Visitor visit && visit.stalls()); }

    /** One worker at a time is on the way to a furnace. Whoever gets no nearer to it loses it to the next one. */
    boolean visit(Kiln kiln, Object worker) {
        if (kilns.get(kiln.at) != kiln || kiln.visitor != worker && held(kiln)) return false;
        kiln.visitor = worker;
        return true;
    }

    /** False when the furnace was somebody else's all along. */
    boolean leave(Kiln kiln, Object worker) {
        if (kiln.visitor != worker) return false;
        kiln.visitor = null;
        return true;
    }

    /** What is in the furnace as the worker closes it, with wood for all of it. */
    void closed(Kiln kiln, String product, int finished, int cooking, Cell stance, int now) { closed(kiln, product, finished, cooking, cooking, stance, now); }
    void closed(Kiln kiln, String product, int finished, int cooking, int lit, Cell stance, int now) { closed(kiln, product, finished, cooking, lit, 0, stance, now); }

    /** @param lit how many of the raw pieces the wood in it is enough for
     * @param arrow ticks that the piece on top has been in the fire, as the menu shows them. At eight lodges of the 26th the crew left them out: nine pieces lay
     * done in the row at a time, and it knew of five */
    void closed(Kiln kiln, String product, int finished, int cooking, int lit, int arrow, Cell stance, int now) {
        kiln.unseen = false;
        kiln.product = product;
        kiln.finished = finished;
        kiln.cooking = cooking;
        kiln.lit = Math.clamp(lit, 0, cooking);
        kiln.cleared = finished + cooking == 0;
        kiln.stance = stance;
        kiln.since = kiln.used = now;
        kiln.begun = now - Math.clamp(arrow, 0, SmeltPlan.COOK_TICKS);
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
        if (++kiln.misses < kiln.tries()) return;
        if (kiln.loaded()) kiln.retry = now + KEEP / 2 * Math.min(3, kiln.misses - LOADED + 1);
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
