package dev.olympus.server;

import dev.olympus.server.SchematicMaterials.Routes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the civilization can do with every block a design may name: it knows the block, the crew can get it, or the crew has it.
 * Judged from an immutable copy of the facts, so it runs on any thread and never changes afterwards. A discovery alone never
 * counts as stock, and stock of something nobody can gather is a hard limit.
 */
final class MaterialAccess {
    enum State {
        DISCOVERED, OBTAINABLE, IN_STOCK;
        String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    /**
     * Facts of one moment, copied on the server thread.
     * @param known block ids the civilization has discovered
     * @param stock items in the crew's packs and in the storage it may use
     * @param tools item ids of usable tools somebody carries
     * @param shut raw materials a skill exists for but no way today, with the reason in plain words
     */
    record Facts(Set<String> known, Map<String, Integer> stock, Set<String> tools, Map<String, String> shut) {
        Facts {
            known = Set.copyOf(known);
            stock = Map.copyOf(stock);
            tools = Set.copyOf(tools);
            shut = Map.copyOf(shut);
        }

        /** Counts change all the time. Only these need new prices. */
        boolean sameWays(Facts other) {
            return known.equals(other.known) && tools.equals(other.tools) && shut.equals(other.shut);
        }
    }

    /** The crew's skills: the recipe book, the raw materials it can gather, and the tool each of them takes. */
    record Skills(List<SchematicMaterials.Recipe> recipes, Set<String> sources, Set<SchematicMaterials.Kind> kinds,
                  Map<String, String> tools) {}

    /** @param open the crew can get more of it today
     *  @param limit all the crew can lay of it: what it holds and what it can make from what it holds. -1 without a limit
     *  @param reason what is missing, or what one piece takes when that is dear. Null when there is nothing to say. */
    record Entry(String item, State state, boolean open, int stock, int limit, double ticks, String reason) {}

    /** What tools, places and recipes alone say about an item. Counts change every minute, this hardly ever does. */
    private record Way(boolean open, double ticks, String reason) {}

    /** One line of the offer to a designer. A limit holds for each block of the line by itself. */
    record Line(String family, String state, List<String> blocks, String note, Integer limit) {}

    /** Room for the whole block table. The controller refuses every block that is not in the offer. */
    static final int LINES = 128, BLOCKS = 1200, NOTE = 96;
    /** One automatic house has at most this many blocks, so a higher limit is none. */
    private static final int HOUSE = 1024;
    /** Up to this many ticks a piece, a material from beside the site has no limit: planks, bricks, glass, smelted stone. */
    private static final int PLAIN = 450;
    /** Cobblestone, its stairs and walls, but nothing that has to go through the furnace. */
    private static final int ROUGH = 120;
    /** Of a material that has to be brought from beyond the site a house only gets the trim: one stack. */
    private static final int TRIM = 64;

    final Facts facts;
    final Routes routes;
    /** The same for a house that somebody has ordered: what nobody has seen yet is looked for. */
    final Routes ordered;
    private final Skills skills;
    private final Map<String, Way> ways;
    private final Map<String, Entry> items;

    private MaterialAccess(Facts facts, Skills skills, Routes routes, Routes ordered, Map<String, Way> ways) {
        this.facts = facts;
        this.skills = skills;
        this.routes = routes;
        this.ordered = ordered;
        this.ways = ways;
        var paid = SchematicMaterials.payable(facts.stock(), routes);
        var items = new LinkedHashMap<String, Entry>();
        for (var row : BlockFamilies.rows().entrySet()) {
            String item = row.getValue().item();
            int stock = facts.stock().getOrDefault(item, 0);
            if (items.containsKey(item) || stock == 0 && !facts.known().contains(row.getKey())) continue;
            var way = ways.get(item);
            int limit = way.open() ? -1 : paid.test(item) ? most(item, facts.stock(), routes) : stock;
            items.put(item, new Entry(item, stock > 0 ? State.IN_STOCK : way.open() || limit > 0 ? State.OBTAINABLE : State.DISCOVERED,
                    way.open(), stock, limit, way.ticks(), limit > 0 ? "only from what the crew holds" : way.reason()));
        }
        this.items = Collections.unmodifiableMap(items);
    }

    /** Judge everything anew. Some twenty milliseconds, so not on the server thread. */
    static MaterialAccess of(Facts facts, Skills skills) {
        var routes = routes(facts, skills, Set.of());
        var ways = new HashMap<String, Way>();
        for (var row : BlockFamilies.rows().values()) ways.computeIfAbsent(row.item(), item -> {
            boolean open = routes.open(item);
            return new Way(open, routes.price(item), open ? price(item, routes) : missing(item, routes, facts, skills));
        });
        return new MaterialAccess(facts, skills, routes, routes(facts, skills, MaterialGates.searched(facts.shut(), facts.known())), ways);
    }

    /** The same tools and places with other packs and chests. Cheap enough for every survey. */
    MaterialAccess stocked(Map<String, Integer> stock) {
        return stock.equals(facts.stock()) ? this
                : new MaterialAccess(new Facts(facts.known(), stock, facts.tools(), facts.shut()), skills, routes, ordered, ways);
    }

    /** How many pieces the stock alone pays for, up to a thousand. */
    private static int most(String item, Map<String, Integer> stock, Routes routes) {
        int low = 0, high = 1;
        while (high < HOUSE && covers(Map.of(item, high), stock, routes)) { low = high; high *= 2; }
        if (high >= HOUSE && covers(Map.of(item, HOUSE), stock, routes)) return HOUSE;
        while (high - low > 1) {
            int middle = (low + high) / 2;
            if (covers(Map.of(item, middle), stock, routes)) low = middle;
            else high = middle;
        }
        return low;
    }

    /** A tool that the crew can make opens its sources, and those may open the next tool. Wood, stone, iron, diamond: four rounds.
     * @param searched closed ones that somebody goes and looks for */
    private static Routes routes(Facts facts, Skills skills, Set<String> searched) {
        var shut = new HashSet<>(facts.shut().keySet());
        shut.removeAll(searched);
        var waiting = new HashMap<String, String>();
        skills.tools().forEach((source, tool) -> { if (!facts.tools().contains(tool)) waiting.put(source, tool); });
        for (int round = 0; ; round++) {
            var closed = new HashSet<>(shut);
            closed.addAll(waiting.keySet());
            var routes = SchematicMaterials.routes(skills.recipes(), skills.sources(), closed, searched, skills.kinds());
            if (round == 8 || !waiting.values().removeIf(routes::open)) return routes;
        }
    }

    Entry get(String item) { return items.get(item); }
    java.util.Collection<Entry> entries() { return items.values(); }
    /** Whether the crew can get more of an item than it holds. */
    boolean open(String item) { return routes.open(item); }

    /** Why the crew cannot bring an item today. */
    String why(String item) {
        return open(item) ? "all of it is spoken for" : missing(item, routes, facts, skills);
    }

    // ---- What is missing, and what one piece takes ----

    private static String missing(String item, Routes routes, Facts facts, Skills skills) {
        String at = item;
        var passed = new LinkedHashSet<String>();
        while (passed.add(at) && passed.size() <= 16) {
            if (HaulPlan.known(at) && !HaulPlan.fetched(at)) return HaulPlan.LEFT;
            if (routes.shut(at)) {
                String why = facts.shut().get(at);
                return cut(why != null ? why : "needs " + article(skills.tools().getOrDefault(at, "tool")) + " for " + name(at));
            }
            var ways = routes.ways(at);
            if (ways.isEmpty()) return unknown(item, at);
            // Follow the way that is open the furthest: of its inputs, the dearest is the one in the way.
            String next = null;
            double least = Double.POSITIVE_INFINITY;
            for (var way : ways) {
                String worst = null;
                double dearest = -1, unknown = 0;
                for (var slot : way.slots()) {
                    if (slot.isEmpty()) continue;
                    String cheap = slot.stream().min(Comparator.comparingDouble(routes::price)).orElseThrow();
                    double price = routes.price(cheap);
                    if (price == Double.POSITIVE_INFINITY) unknown++;
                    if (price > dearest) { dearest = price; worst = cheap; }
                }
                double score = dearest == Double.POSITIVE_INFINITY ? Double.MAX_VALUE / 1e3 * unknown : dearest;
                if (score < least) { least = score; next = worst; }
            }
            if (next == null) break;
            at = next;
        }
        // Slime balls and slime blocks are made from each other. The loose thing is what somebody has to find.
        return unknown(item, passed.stream().filter(found -> BlockFamilies.ofItem(found) == null).reduce((before, last) -> last).orElse(item));
    }

    /** No skill leads there. Name the piece in the way unless it is the block itself in another shape. */
    private static String unknown(String item, String leaf) {
        String known = MaterialGates.lacking(leaf);
        if (known != null) return known;
        String own = BlockFamilies.ofItem(item);
        return cut(leaf.equals(item) || own != null && own.equals(BlockFamilies.ofItem(leaf)) ? "the crew cannot get this yet"
                : "the crew cannot get " + name(leaf) + " yet");
    }

    /** "9 gold ingots per block" for anything that eats a dear raw material. Timber, stone and sand need no remark. */
    private static String price(String item, Routes routes) {
        if (routes.source(item)) return null;
        var plan = SchematicMaterials.plan(Map.of(item, 48), Map.of(), routes);
        String dearest = null;
        long most = 0;
        for (var raw : plan.gather().entrySet()) {
            int ticks = SchematicMaterials.gatherTicks(raw.getKey());
            if (ticks < 100 || common(raw.getKey()) || (long) ticks * raw.getValue() <= most) continue;
            most = (long) ticks * raw.getValue();
            dearest = raw.getKey();
        }
        if (dearest == null) return null;
        double each = plan.gather().get(dearest) / 48.0;
        if (each >= 0.75) {
            String count = number(each);
            // From the Nether a wall is a matter of hours, and whoever orders one should know before.
            long minutes = HaulPlan.known(dearest) ? Math.round(each * SchematicMaterials.gatherTicks(dearest) * 64 / 1200) : 0;
            return cut(count + " " + (count.equals("1") ? name(dearest) : plural(dearest)) + " per block"
                    + (minutes < 10 ? "" : ", about " + minutes + " minutes of work a stack"));
        }
        long blocks = Math.round(1 / each);
        return blocks > 16 ? null : cut("1 " + name(dearest) + " per " + blocks + " blocks");
    }

    private static boolean common(String raw) { return raw.endsWith("_log") || raw.endsWith("_stem") || raw.endsWith("cobblestone"); }
    private static String number(double n) { return n == Math.rint(n) ? String.valueOf((int) n) : String.valueOf(Math.round(n * 10) / 10.0); }
    static String name(String item) { return item.replace('_', ' '); }
    private static String plural(String item) {
        return name(item) + (item.endsWith("ingot") || item.endsWith("ball") || item.endsWith("crystal") || item.endsWith("shard")
                || item.endsWith("brick") || item.equals("diamond") || item.equals("emerald") ? "s" : "");
    }
    private static String article(String tool) { return (tool.endsWith("s") ? "" : "aeiou".indexOf(tool.charAt(0)) >= 0 ? "an " : "a ") + name(tool); }
    private static String cut(String text) { return text.length() <= NOTE ? text : text.substring(0, NOTE); }

    // ---- The whole bill at once ----

    /** The truth for a finished design: together, from the same stock, with nothing left over that nobody can bring. */
    boolean covers(Map<String, Integer> bill) { return covers(bill, facts.stock(), routes); }

    private static boolean covers(Map<String, Integer> bill, Map<String, Integer> stock, Routes routes) {
        var plan = SchematicMaterials.plan(bill, stock, routes);
        return plan.missing().isEmpty() && plan.shut().isEmpty();
    }

    SchematicMaterials.Plan plan(Map<String, Integer> bill) { return SchematicMaterials.plan(bill, facts.stock(), routes); }

    // ---- The offer ----

    /** The era of the hardest place or tool that is open to the crew: 1 wood and stone, 2 metal, 3 Nether, 4 rare, 5 End. */
    int era() {
        int era = 1;
        for (var row : BlockFamilies.rows().entrySet()) {
            int at = BlockFamilies.family(row.getValue().family()).era();
            if (at <= era) continue;
            var entry = items.get(row.getValue().item());
            if (entry != null && entry.open()) era = at;
        }
        return era;
    }

    /**
     * What a designer may use, best first. A house that the crew starts by itself gets only what is there or can be got today,
     * and dear or distant things only as trim. A young crew builds from what lies beside the site and leaves the rest alone.
     * A Studio design also sees what the civilization merely knows of.
     * @param near raw materials within reach of the site, or null without a site
     */
    List<Line> offer(boolean studio, Set<String> near) {
        int era = era();
        // Worker ticks that one kind may cost an automatic house. A crew with the Nether at hand can afford a quartz front.
        long budget = 24_000L * Math.min(6, 1 << Math.max(0, era - 1));
        record Key(String family, State state, String missing, Integer limit) {}
        var groups = new LinkedHashMap<Key, List<String>>();
        var local = new HashSet<String>();
        var beside = near == null ? null : from(near);
        // Every crew digs for stone. It is the one thing that a young crew also brings from a little further away.
        Routes dug = null;
        if (near != null && era == 1 && !near.contains("cobblestone")) {
            var more = new HashSet<>(near);
            more.add("cobblestone");
            dug = from(more);
        }
        for (var row : BlockFamilies.rows().entrySet()) {
            var entry = items.get(row.getValue().item());
            if (entry == null || !studio && (entry.state() == State.DISCOVERED || clutter(row.getKey(), row.getValue()))) continue;
            Integer limit = null;
            if (!entry.open()) limit = entry.limit() > 0 ? entry.limit() : null;
            else if (!studio) {
                boolean here = beside == null || beside.open(entry.item());
                if (here) local.add(row.getValue().family());
                else if (era == 1 && entry.stock() == 0 && (dug == null || !dug.open(entry.item())
                        || entry.ticks() > ROUGH && !row.getValue().family().equals("workshop"))) continue;
                if (!here || entry.ticks() > PLAIN) {
                    int most = Integer.highestOneBit((int) Math.min(HOUSE, budget / Math.max(1, entry.ticks())));
                    most = Math.max(here ? most : Math.min(most, TRIM), entry.stock());
                    if (most < 1) continue;
                    if (most < HOUSE) limit = most;
                }
            }
            groups.computeIfAbsent(new Key(row.getValue().family(), entry.state(), entry.open() ? null : entry.reason(), limit),
                    k -> new ArrayList<>()).add(row.getKey());
        }
        var ranked = new ArrayList<>(groups.entrySet());
        ranked.sort(Comparator.comparingDouble(g -> rank(g.getKey().family(), g.getKey().state(), g.getKey().limit(), walls(g.getValue()), local, era, studio)));
        // The best line of every family comes before the second line of any.
        int room = studio ? LINES : 32;
        var seen = new HashSet<String>();
        var kept = new HashSet<Key>();
        for (var g : ranked) if (kept.size() < room && seen.add(g.getKey().family())) kept.add(g.getKey());
        for (var g : ranked) if (kept.size() < room) kept.add(g.getKey());
        ranked.removeIf(g -> !kept.contains(g.getKey()));
        // Everybody gets the same share, so that no colour chart of wool pushes the last families off the list.
        int share = studio ? BLOCKS : 20, most = studio ? BLOCKS : 240;
        while (share > 1) {
            int each = share;
            if (ranked.stream().mapToInt(g -> Math.min(each, g.getValue().size())).sum() <= most) break;
            share--;
        }
        var lines = new ArrayList<Line>();
        for (var g : ranked) {
            var blocks = g.getValue().stream().sorted(Comparator.comparingInt(b -> shape(b, BlockFamilies.row(b)))).limit(share).toList();
            var key = g.getKey();
            lines.add(new Line(key.family(), key.state().id(), blocks, key.missing() != null ? key.missing() : dear(blocks), key.limit()));
        }
        return List.copyOf(lines);
    }

    private Routes from(Set<String> near) {
        return SchematicMaterials.routes(skills.recipes(), near.stream().filter(routes::open).collect(java.util.stream.Collectors.toSet()),
                Set.of(), skills.kinds());
    }

    /** For a design without a surveyed plot. */
    List<Line> offer(boolean studio) { return offer(studio, null); }

    /** The price of the first block in a line stands for the line: "iron block: 9 iron ingots per block". */
    private String dear(List<String> blocks) {
        for (var block : blocks) {
            String item = BlockFamilies.row(block).item(), price = items.get(item).reason();
            if (price != null) return cut(blocks.size() == 1 ? price : name(item) + ": " + price);
        }
        return null;
    }

    /** Low is first. Young settlements see their own timber and stone first, late ones the noble materials they have earned. */
    private static double rank(String family, State state, Integer limit, boolean walls, Set<String> local, int era, boolean studio) {
        int age = BlockFamilies.family(family).era();
        double rank = state == State.DISCOVERED ? 1000 : 0;
        if (limit != null) rank += 40;
        if (state == State.IN_STOCK) rank -= 8;
        if (local.contains(family)) rank -= 60;
        if (era >= 3) rank -= age >= 2 ? 90 + age : 0;
        else rank += 10 * age;
        // Bare earth and furniture never lead a list, and no house goes without light, a chest and windows.
        if (family.equals("ground")) return rank + 200;
        if (!studio && (family.equals("workshop") || family.equals("glass"))) return Math.min(rank + 3, -45);
        return walls ? rank : rank + (studio ? 7 : 100);
    }

    /** Whole walls and roofs come from families with stairs. The rest are accents and furniture. */
    private static boolean walls(List<String> blocks) {
        return blocks.stream().anyMatch(block -> BlockFamilies.row(block).shape().equals("stairs"));
    }

    private static int shape(String block, BlockFamilies.Row row) {
        // Waxed copper is the same block with a coat on.
        if (clutter(block, row) || block.startsWith("waxed_")) return 9;
        return switch (row.shape()) {
            case "cube", "column" -> 0;
            case "stairs" -> 1;
            case "slab" -> 2;
            case "wall", "fence", "gate", "pane", "bars" -> 3;
            case "door", "trapdoor", "lantern", "torch", "chain" -> 4;
            default -> 5;
        };
    }

    /** Small parts that only cost a model attention in a small house. */
    private static boolean clutter(String block, BlockFamilies.Row row) {
        return block.endsWith("_button") || block.endsWith("_pressure_plate") || block.endsWith("sign") || row.shape().equals("pot")
                || block.endsWith("_banner") || block.endsWith("shulker_box") || block.equals("daylight_detector") || block.equals("farmland");
    }
}
