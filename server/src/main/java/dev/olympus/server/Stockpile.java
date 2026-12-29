package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.HomeStores.Building;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Raw material for the next house, gathered while nobody waits for one. A lodge of 1,240 blocks took three and a quarter minutes with everything in a house
 * next door, and more than six with nothing. Residents who have their tools and armor bring a load each into the boxes of a finished house, up to about one
 * lodge, and the site takes it from there, see {@link HouseStock}. Nobody keeps this as a job and nothing is remembered about anybody: each one is asked
 * anew what is lacking, and whoever a player calls comes with what is in the pack.
 * <p>
 * Stones come out of a pit beside the village, for two at a time, and only those for the fire, see {@link Hearth}. The walls get theirs from the crew: 1,600 to
 * 2,300 were in the packs when a house was ordered. With 512 as the goal three crews dug 600 to 700 before the order, and took 0 to 128 of them raw after it.
 */
final class Stockpile {
    /**
     * What one lodge takes. Boards count as a quarter of a log. The logs come first, see {@link #EARLY} for the sand: in a model of three lodges 440 of them saved 1,470 ticks, and 256
     * cobblestone without them 140. A house is drawn in one wood, so only that one counts: beside 150 logs of oak 91 of birch lay in the
     * boxes until the last ten blocks, and ten people went for oak. Wood in the packs comes to the site with everybody and counts as well, except for
     * what each one keeps. Of the stones 200 burn and 64 become the eight furnaces, and two people bring them. What burns, is done or stands there counts.
     * <p>Sand counts only in the boxes and in the fire at home, for that is all that the fire can have: at one house 288 were in the packs, most of them in the
     * mine, so nobody went for any, and not one pane was done. A house takes 96. Nobody goes while less than 32 are lacking, so the goal is that much higher.
     */
    enum Kind {
        WOOD(500), STONE(264), SAND(120);
        final int goal;
        Kind(int goal) { this.goal = goal; }
    }
    static final int LOAD = 64;
    /** Blocks to the house for somebody who brings less than half a load of sand. */
    private static final int NEAR = 40;
    /** How many dig for stones at the same time, loads that one of them brings, and the pickaxe that it takes, of stone. */
    static final int DIGGERS = 2, DUG = SupplyPlan.PACK / LOAD;
    private static final int PICK = 2;
    /** Tick of the day until which somebody goes for two loads of wood at once. The slowest trip for one load took 5,100 ticks. */
    private static final int MORNING = 5_000;
    /** Ticks for which nobody closes the pit between two loads, and after a pit without a handful of stones for which nobody begins another. */
    private static final int PIT = 2_400;
    /** Trees and sand within so many blocks of a finished house stay where they are, for the look and for the next house. 440 logs are about eighty trees. */
    static final int VILLAGE = 48;
    /** Blocks to the house for somebody who begins, and to a tree or to sand that the crew has seen. */
    private static final int CLOSE = 96, KNOWN = 128;
    /** Blocks from the house to whoever is at it. */
    private static final int BESIDE = 8;
    /** Free slots for a load, and ticks between two questions of the whole crew. */
    private static final int ROOM = 5, PAUSE = 40;
    /** The same as for a trip of the timber crew. By the later hour nobody is home before dark. */
    private static final int HEALTH = 14, FOOD = 14, EVENING = 10_000, DUSK = 12_000;
    /** Stays in the pack for tools and steps. */
    private static final int OWN_LOGS = 12, OWN_STONES = 24;
    private static final int VISITS = 3;

    private final Map<Trip, Kind> out = new HashMap<>();
    /** The next question of the whole crew, the tick until which the pit stays open, until which nobody digs, and until which nobody goes to the row again in vain. */
    private int next, open, vain, cold;
    /** The middle of the house for which they dig, and the stones when somebody last looked: in the boxes and the fire, and in packs close by. */
    private BlockPos quarry;
    private int stones, packs;
    /** Pieces of sand and glass in each pack that has some, for the log. */
    private final List<Integer> sand = new java.util.ArrayList<>();

    /**
     * Logs that are there or on their way when the first one goes for sand. It has to burn once it is there, 2,400 ticks for all of a house, and the first ones to leave
     * all went for wood. Of seven houses of the 29th December three had 92 pieces or more in the boxes at the order and were done after 3,900 to 4,700 ticks. The others
     * had 17 to 64, the wall waited for its windows beside empty furnaces, and it took 5,300 to 6,700.
     */
    static final int EARLY = 4 * LOAD;

    /**
     * The first kind that is lacking, or null. As long as less than half a load of a kind is lacking nobody goes for it.
     * @param there pieces in the houses, @param coming trips that are out for each, @param from kinds to choose from
     */
    static Kind lacking(Map<Kind, Integer> there, Map<Kind, Integer> coming, Set<Kind> from) {
        if (from.contains(Kind.SAND) && lacks(Kind.SAND, there, coming) && Kind.WOOD.goal - open(Kind.WOOD, there, coming) >= EARLY) return Kind.SAND;
        for (var kind : Kind.values()) if (from.contains(kind) && lacks(kind, there, coming)) return kind;
        return null;
    }

    private static int open(Kind kind, Map<Kind, Integer> there, Map<Kind, Integer> coming) {
        return kind.goal - there.getOrDefault(kind, 0) - LOAD * coming.getOrDefault(kind, 0);
    }

    private static boolean lacks(Kind kind, Map<Kind, Integer> there, Map<Kind, Integer> coming) { return open(kind, there, coming) >= LOAD / 2; }

    /**
     * How many loads one trip brings. The birch stood 110 to 190 blocks away: 64 logs took 1,300 to 1,650 ticks at the trees, and the way there and back 2,600.
     * @param lacking pieces that nobody brings yet, @param day tick of the day
     */
    static int loads(Kind kind, int lacking, long day) { return kind == Kind.STONE ? DUG : kind == Kind.WOOD && day < MORNING && lacking >= 2 * LOAD ? 2 : 1; }

    /** Whether one more load leaves half of the boxes to everybody else. @param free empty slots, @param held stacks of the stock, @param coming loads on their way */
    static boolean room(int free, int held, int coming) { return 2 * (held + coming + 1) <= free + held; }

    /** A third of the crew at once, and half as many of those who still need a pickaxe of diamond. */
    static boolean spare(int residents, int out, boolean diamond) { return out < residents / (diamond ? 3 : 6); }

    /** One more in the pit beside those who are out for something else, and never more than a third of the crew with them. */
    static boolean digs(int residents, int out, int diggers) { return diggers < DIGGERS && spare(residents, out, true); }

    /** Somebody will come back to this pit. @param site what it was dug for, @param building whether a house is being built near it */
    boolean digs(BlockPos site, int now, boolean building) { return !building && site != null && site.equals(quarry) && now < open; }

    /** Somebody sets out for stones or brings some. */
    void digs(BlockPos site, int now) {
        quarry = site;
        open = now + PIT;
    }

    static Kind kind(String item) {
        return item.endsWith("_log") && HouseEnvelope.log(item) || HouseEnvelope.family(item, "_planks") ? Kind.WOOD : item.equals("cobblestone") ? Kind.STONE
                : item.equals("sand") || item.equals("glass") ? Kind.SAND : null;
    }

    /** What lies there by kinds, a board as a quarter of a log. Of the wood only that of the next house. @param main that wood, or null as long as nobody knows it */
    static Map<Kind, Integer> count(Map<String, Integer> goods, String main) {
        var there = new EnumMap<Kind, Integer>(Kind.class);
        goods.forEach((item, count) -> { if (kind(item) != null && kind(item) != Kind.WOOD) there.merge(kind(item), count, Integer::sum); });
        int logs = main == null ? 0 : woods(goods).getOrDefault(main, 0) / 4;
        if (logs > 0) there.put(Kind.WOOD, logs);
        return there;
    }

    /** Logs that the site does not need any more for its fire. One is four boards, and a board burns a piece and a half. */
    static int burnt(Map<String, Integer> goods, Map<String, Integer> burning) {
        return Hearth.GOALS.keySet().stream().mapToInt(item -> goods.getOrDefault(item, 0) + burning.getOrDefault(item, 0)).sum() / 6;
    }

    /** Stones that nobody brings again: those that burn or are done, as many as a house takes, and what the furnaces are made of. */
    static int fired(Map<String, Integer> goods, Map<String, Integer> burning, int furnaces) {
        return Math.min(Hearth.GOALS.get("stone"), goods.getOrDefault("stone", 0) + burning.getOrDefault("stone", 0)) + SmeltPlan.ROCK * Math.min(furnaces, Hearth.ROW);
    }

    /** Boards that each wood makes. */
    private static Map<String, Integer> woods(Map<String, Integer> goods) {
        var boards = new java.util.TreeMap<String, Integer>();
        goods.forEach((item, count) -> {
            if (kind(item) == Kind.WOOD) boards.merge(species(item), item.endsWith("_planks") ? count : 4 * count, Integer::sum);
        });
        return boards;
    }

    private static String species(String item) { return item.endsWith("_planks") ? item.substring(0, item.length() - 7) : CraftPlan.logFamily(item); }

    /**
     * What all residents have in their packs beyond what each one keeps, and of the sand only what somebody has just taken out for the fire. One pass over them,
     * in the same turn as the look at the houses.
     * @return stones that somebody above the ground near this house would bring in when asked. Those out of the pit are on their way already.
     */
    private int carried(EntityPlayerMPFake p, Building house, Map<String, Integer> goods) {
        int stones = 0;
        sand.clear();
        for (var other : p.level().players()) if (other instanceof EntityPlayerMPFake) {
            var pack = new HashMap<String, Integer>();
            for (var stack : other.getInventory().getNonEquipmentItems()) if (!stack.isEmpty()) pack.merge(FieldTools.id(stack), stack.getCount(), Integer::sum);
            spare(pack, goods);
            int raw = pack.getOrDefault("sand", 0) + pack.getOrDefault("glass", 0);
            if (raw > 0) sand.add(raw);
            // Out of the boxes and not yet in the fire. Another one would set out for the same pieces.
            if (raw > 0 && out.keySet().stream().anyMatch(trip -> trip.due.containsKey("sand") && trip.who.equals(other.getUUID()))) goods.merge("sand", raw, Integer::sum);
            if (other.getBlockY() >= HomeStores.SURFACE && house.distance(other.blockPosition()) <= CLOSE
                    && out.keySet().stream().noneMatch(trip -> trip.kind == Kind.STONE && trip.who.equals(other.getUUID()))) stones += stones(pack);
        }
        return stones;
    }

    /** Stones in a pack that are worth a way to the boxes. */
    static int stones(Map<String, Integer> pack) {
        int spare = pack.getOrDefault("cobblestone", 0) - OWN_STONES;
        return spare >= LOAD ? spare : 0;
    }

    /** Whether somebody so many blocks from the house brings these pieces in. Of sand a handful is enough for one furnace, and nobody keeps any of it. */
    static boolean brings(Kind kind, int pieces, double way) { return pieces >= (kind != Kind.SAND ? LOAD : way > NEAR ? LOAD / 2 : SmeltPlan.LEAST); }

    /** Adds the wood of a pack beyond what its owner keeps. */
    static void spare(Map<String, Integer> pack, Map<String, Integer> goods) {
        pack.forEach((item, count) -> { if (kind(item) == Kind.WOOD && count > own(item)) goods.merge(item, count - own(item), Integer::sum); });
    }

    /** Logs of a lodge of 1,240 blocks, with a quarter of one for each of its boards. */
    static final int HOUSE = 420;

    /**
     * The wood to draw a house in: the one of which the crew has enough together with the trees around the site, and of several like that the one of which most lies
     * ready. When none is enough, the one of which there is most. Null when the crew knows of less than a load of any. A house was drawn in birch because of 131 logs
     * in the boxes. The rest of the birch stood eighty blocks away and more, the trees at the site were oaks, and the last forty blocks took 4,000 ticks.
     * The stock asks the same with the trees around the house that it lies in, and gathers no other: 282 logs of birch lay ready for a house of oak.
     * @param goods what the crew can use there, @param trees logs in the trees around the site that somebody has seen
     */
    static String drawn(Map<String, Integer> goods, Map<String, Integer> trees) {
        var ready = woods(goods);
        var all = new java.util.TreeMap<String, Integer>(trees);
        ready.forEach((wood, boards) -> all.merge(wood, boards / 4, Integer::sum));
        return all.entrySet().stream().filter(e -> e.getValue() >= LOAD)
                .max(java.util.Comparator.<Map.Entry<String, Integer>>comparingInt(e -> Math.min(HOUSE, e.getValue())).thenComparingInt(e -> ready.getOrDefault(e.getKey(), 0)))
                .map(Map.Entry::getKey).orElse(null);
    }

    /** Blocks around a site in which it asks for trees, one after the other. As far as anybody walks for a load. */
    static final int[] RINGS = {MaterialDesk.TREES, 128, 256, 512, MaterialTrip.KNOWN};

    /**
     * The same with trees from further away when there is no load of any wood at the site: the first ring in which the crew knows of one, or else the wood
     * whose trees stand nearest. On a plain of snow on the 26th December nobody knew a tree within 64 blocks. The house was drawn in oak, as always, and the oaks
     * that anybody had seen were fifty logs. Later the choice there was between 25 logs of spruce, 17 of them within 256 blocks, and 30 of oak beyond that. Where few
     * trees are known, the numbers say little about what grows there: the houses of oak came to 302, 380 and 393 blocks, those of spruce to 715 and 719. In the second of
     * these somebody had seen five logs of spruce and no other tree. That says more than nothing does. Null when nobody has seen any.
     * @param trees logs of each wood within so many blocks, asked for one ring after the other until one is enough
     */
    static String drawn(Map<String, Integer> goods, java.util.function.IntFunction<Map<String, Integer>> trees) {
        String nearest = null, only = null;
        for (int ring : RINGS) {
            var seen = trees.apply(ring);
            String wood = drawn(goods, seen);
            if (wood != null) return wood;
            if (nearest == null) nearest = most(seen, SupplyPlan.TREE);
            if (only == null) only = most(seen, 1);
        }
        return nearest == null ? only : nearest;
    }

    /** The wood with the most logs, and with so many at least. */
    private static String most(Map<String, Integer> seen, int least) {
        return seen.entrySet().stream().filter(e -> e.getValue() >= least).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    /** Stays in the pack of everybody. */
    static int own(String item) { return kind(item) == Kind.SAND ? 0 : item.endsWith("_planks") ? 4 * OWN_LOGS : kind(item) == Kind.WOOD ? OWN_LOGS : OWN_STONES; }

    static Civilization.Goal goal() {
        return new Civilization.Goal("Gather for the next house", List.of("Bring a full load", "Put it into a finished house"), 0, "Nobody has ordered one yet", "");
    }

    /** A load for the next house, or null. At most 64 houses with their boxes and 24 reports of each wood, twice a second at the most. */
    Skill next(EntityPlayerMPFake p, Tasks tasks) {
        int now = p.level().getServer().getTickCount();
        if (now < next || !p.onGround() || !Farm.ready(p) || p.level() != p.level().getServer().overworld() || p.getBlockY() < HomeStores.SURFACE
                || p.getHealth() < HEALTH || p.getFoodData().getFoodLevel() < FOOD || Math.floorMod(p.level().getOverworldClockTime(), 24_000L) > DUSK
                || FieldTools.level(p, "axe") < 1 || FieldTools.level(p, "pickaxe") < 1 || !FieldKit.missing(p, false).isEmpty()
                || p.getInventory().getNonEquipmentItems().stream().filter(stack -> stack.isEmpty()).count() < ROOM
                || tasks.claims().inYard(p.blockPosition()) || CaveAscent.underBank(p) || tasks.homes.runningNear(p.blockPosition(), HomeStores.RANGE)) return null;
        tasks.homes.recall(p.level());
        long residents = p.level().players().stream().filter(EntityPlayerMPFake.class::isInstance).count();
        int diggers = (int) out.keySet().stream().filter(trip -> trip.digs).count();
        boolean free = spare((int) residents, out.size() - diggers, FieldKit.diamondPick(p));
        boolean digs = now >= vain && FieldTools.level(p, "pickaxe") >= PICK && digs((int) residents, out.size(), diggers);
        if (!free && !digs) return null;
        next = now + PAUSE;
        var goods = new HashMap<String, Integer>();
        Building house = null;
        int slots = 0;
        var homes = tasks.homes.shelves(p);
        for (var shelves : homes) {
            shelves.goods().forEach((item, count) -> goods.merge(item, count, Integer::sum));
            slots += shelves.free();
            if (house == null && shelves.free() > 0) house = shelves.house();
        }
        if (house == null || house.distance(p.blockPosition()) > CLOSE) return null;
        int held = goods.entrySet().stream().filter(e -> kind(e.getKey()) != null).mapToInt(e -> Math.ceilDiv(e.getValue(), 64)).sum();
        if (!room(slots, held, out.keySet().stream().mapToInt(trip -> trip.loads).sum())) return null;
        var coming = new EnumMap<Kind, Integer>(Kind.class);
        out.forEach((trip, kind) -> coming.merge(kind, trip.loads, Integer::sum));
        packs = carried(p, house, goods);
        // Whoever is on the way decides as well, or two go for two kinds at the same time.
        var soon = new HashMap<>(goods);
        out.forEach((trip, kind) -> { if (kind == Kind.WOOD) soon.merge(trip.item, LOAD * trip.loads, Integer::sum); });
        String main = drawn(soon, tasks.claims().woods(house.min(), MaterialDesk.TREES));
        var there = count(goods, main);
        // What burns already is for the next house as well, and nobody goes for it once more.
        var fire = hearth(tasks, homes, house, now);
        var burning = tasks.claims().loads.holding(Hearth.of(fire));
        burning.forEach((item, count) -> { if (kind(item) != null) there.merge(kind(item), count, Integer::sum); });
        there.merge(Kind.WOOD, burnt(goods, burning), Integer::sum);
        there.merge(Kind.STONE, fired(goods, burning, tasks.claims().loads.row(Hearth.of(fire), now).standing()), Integer::sum);
        stones = there.get(Kind.STONE);
        var packed = new EnumMap<Kind, String>(Kind.class);
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            String item = stack.isEmpty() ? "" : FieldTools.id(stack);
            if (kind(item) != null && !item.endsWith("_planks") && brings(kind(item), spare(p, item), house.distance(p.blockPosition()))
                    && (kind(item) != Kind.WOOD || main == null || main.equals(species(item))))
                packed.put(kind(item), item);
        }
        var kind = lacking(there, coming, packed.keySet());
        boolean carries = kind != null;
        // The fire takes the longest of all, so it comes before the load. Nobody walks far for that alone.
        if (now >= cold && fire.distance(p.blockPosition()) <= Hearth.CLOSE && Hearth.wants(p, tasks, fire, shelf(tasks, homes, fire), main)) {
            var trip = new Trip(p, tasks, fire, carries ? kind : Kind.STONE, carries ? packed.get(kind) : null, true, 1);
            Olympus.LOG.info("event=stockpile agent={} item={} carries=true house=\"{}\" there={} sand={} wood={} coming={} free={} hearth=true", p.getScoreboardName(), trip.item, fire.name(), there,
                    sand, main, coming, slots);
            out.put(trip, trip.kind);
            return trip;
        }
        if (Math.floorMod(p.level().getOverworldClockTime(), 24_000L) > EVENING) return null;
        String wood = carries || !free ? null : wood(p, tasks, house, main, now, VILLAGE);
        // Nobody knows a tree far enough from the houses. One looks for more of what grows here.
        if (!carries && free && wood == null && !coming.containsKey(Kind.WOOD)) wood = wood(p, tasks, house, main, now, 0);
        if (!carries) {
            var known = EnumSet.noneOf(Kind.class);
            if (wood != null) known.add(Kind.WOOD);
            // Nobody digs for what a mate has in the pack close by.
            if (digs && lacks()) known.add(Kind.STONE);
            if (free && seen(p, tasks, house, "sand", now, VILLAGE) >= 0) known.add(Kind.SAND);
            kind = lacking(there, coming, known);
        }
        if (kind == null) return null;
        int loads = carries ? 1 : loads(kind, kind.goal - there.getOrDefault(kind, 0) - LOAD * coming.getOrDefault(kind, 0), Math.floorMod(p.level().getOverworldClockTime(), 24_000L));
        var trip = new Trip(p, tasks, house, kind, carries ? packed.get(kind) : kind == Kind.WOOD ? wood : kind == Kind.STONE ? "cobblestone" : "sand", carries, loads);
        if (trip.digs) digs(middle(house), now);
        Olympus.LOG.info("event=stockpile agent={} item={} carries={} house=\"{}\" there={} packs={} sand={} wood={} coming={} free={} loads={}", p.getScoreboardName(), trip.item, carries,
                house.name(), there, packs, sand, main, coming, slots, loads);
        out.put(trip, kind);
        return trip;
    }

    /** The house of this village with the furnaces beside it. Whoever goes there first may still be on the way. */
    private Building hearth(Tasks tasks, List<HomeStores.Shelves> homes, Building house, int now) {
        return Hearth.village(tasks.homes.buildings(), homes, house, one -> tasks.claims().loads.row(Hearth.of(one), now).standing() > 0 || out.keySet().stream().anyMatch(trip -> one.equals(trip.fire)));
    }

    /** The nearest wood that somebody knows, or more of the one that they have. */
    private static String wood(EntityPlayerMPFake p, Tasks tasks, Building house, String main, int now, int margin) {
        String best = null;
        double least = Double.MAX_VALUE;
        for (var species : main == null ? CraftPlan.woods() : List.of(main)) {
            double way = seen(p, tasks, house, species + "_log", now, margin);
            if (way < 0 || way >= least) continue;
            best = species + "_log";
            least = way;
        }
        return best;
    }

    private static BlockPos middle(Building house) {
        return new BlockPos((house.min().getX() + house.max().getX()) / 2, house.min().getY() + 1, (house.min().getZ() + house.max().getZ()) / 2);
    }

    /** More stones than what is on its way. The last one out of the pit closes it otherwise. */
    private boolean lacks() {
        int coming = out.entrySet().stream().filter(e -> e.getValue() == Kind.STONE).mapToInt(e -> e.getKey().loads).sum();
        return lacking(Map.of(Kind.STONE, stones + packs), Map.of(Kind.STONE, coming), EnumSet.of(Kind.STONE)) != null;
    }

    /** Blocks from the house to the nearest of it that somebody has seen and nobody needs to leave there, or a negative number. */
    private static double seen(EntityPlayerMPFake p, Tasks tasks, Building house, String item, int now, int margin) {
        int x = (house.min().getX() + house.max().getX()) / 2, z = (house.min().getZ() + house.max().getZ()) / 2;
        var lead = tasks.claims().vision.forage.lead(item, x, z, x, z, KNOWN, now, patch -> margin > 0 && tasks.claims().besideHouse(new BlockPos(patch.x(), patch.y(), patch.z()), margin)
                || item.endsWith("_log") && !patch.item().equals(item));
        return lead == null ? -1 : lead.distance(x, z);
    }

    /**
     * What the fire of this house can have: all in its own boxes, and nothing in the packs of others. Somebody set out for the row three times in two seconds because
     * a mate had fifty sand. What is done or burns at other houses counts too, so that nobody burns it twice.
     */
    private static Map<String, Integer> shelf(Tasks tasks, List<HomeStores.Shelves> homes, Building house) {
        var goods = new HashMap<String, Integer>();
        for (var shelves : homes) {
            boolean here = shelves.house().equals(house);
            shelves.goods().forEach((item, count) -> { if (here || Hearth.GOALS.containsKey(item)) goods.merge(item, count, Integer::sum); });
            if (!here) tasks.claims().loads.holding(Hearth.of(shelves.house())).forEach((item, count) -> goods.merge(item, count, Integer::sum));
        }
        return goods;
    }

    /** Pieces that this resident needs neither for tools nor for steps. */
    private static int spare(EntityPlayerMPFake p, String item) { return HomeStores.count(p, item) - own(item); }

    /** One load from the field, or out of the pack, into the house. On the way in it goes by the fire, see {@link Hearth}. */
    final class Trip extends JobSteps {
        private final java.util.UUID who;
        private final Tasks tasks;
        private final Building house;
        private final Kind kind;
        final String item;
        /** Steps at the furnaces: eight to empty, to set down and to fill, and what comes before. */
        private static final int STEPS = 3 * Hearth.ROW + 12;
        /** Out of a pit, and so many loads that others reckon with. */
        final boolean digs;
        final int loads;
        private boolean gathered;
        private int visits, stays = -1, steps, had, share;
        private boolean tended;
        /** The house beside which the furnaces are, from the first step there, and where they go while there is none. */
        private Building fire;
        private final Hearth.Corner corner = new Hearth.Corner();
        /** The pack before the visit for the fire, what of it stays there, and what that visit was for. */
        private Map<String, Integer> before = Map.of(), own, due = Map.of();

        Trip(EntityPlayerMPFake p, Tasks tasks, Building house, Kind kind, String item, boolean gathered, int loads) {
            who = p.getUUID();
            this.tasks = tasks;
            this.house = house;
            this.kind = kind;
            this.item = item;
            this.gathered = gathered;
            digs = kind == Kind.STONE && !gathered;
            this.loads = loads;
        }

        @Override String name() { return "Gathering for the next house ·"; }

        @Override Skill next(EntityPlayerMPFake p) {
            if (!p.onGround()) return new BuildRow.Settle();
            if (!gathered) {
                gathered = true;
                return gather(p);
            }
            if (digs && stays < 0) {
                int now = p.level().getServer().getTickCount();
                if (HomeStores.count(p, item) - had < SupplyPlan.HANDFUL) vain = now + PIT;
                else digs(middle(house), now);
            }
            if (steps < STEPS && tend(p) instanceof Skill work) return work;
            steps = STEPS;
            // So much and no more, or the boxes fill up. The rest stays in the pack like any other supplies. Of stones it is all that somebody has brought up.
            if (stays < 0) stays = item == null ? 0 : Math.max(0, spare(p) - Math.max(LOAD * loads, kind == Kind.STONE ? kind.goal - stones : 0));
            return cargo(p) == null || visits++ >= VISITS ? null : tasks.homes.unload(null, p, tasks, this::cargo);
        }

        /**
         * One round at the furnaces of the village, or null. One visit to the boxes there for all of them, then what is done comes out and the next pieces go in.
         * Nobody waits there, and who comes home after dusk goes straight into the house.
         */
        private Skill tend(EntityPlayerMPFake p) {
            int now = p.level().getServer().getTickCount();
            if (!Farm.ready(p) || tasks.homes.runningNear(house.min(), HomeStores.RANGE)
                    || steps == 0 && (now < cold || Math.floorMod(p.level().getOverworldClockTime(), 24_000L) > DUSK)) return null;
            var homes = tasks.homes.shelves(p);
            var at = fire == null ? hearth(tasks, homes, house, now) : fire;
            var goods = shelf(tasks, homes, at);
            String main = drawn(goods, tasks.claims().woods(at.min(), MaterialDesk.TREES));
            if (steps == 0 && (at.distance(p.blockPosition()) > Hearth.PAST || !Hearth.wants(p, tasks, at, goods, main))) return null;
            fire = at;
            if (steps++ == 0 && fire.distance(p.blockPosition()) > BESIDE) return HouseTrip.over(tasks, p, fire, fire.max(), BESIDE);
            if (own == null) own = Hearth.own(SchematicSupply.held(p));
            if (share == 0) {
                var round = Hearth.round(p, tasks, fire, goods, main);
                share = round == null ? Hearth.SOME : round.share();
                if (round != null && !round.due().isEmpty()) {
                    before = SchematicSupply.held(p);
                    due = round.due();
                    return HouseTrip.fetch(tasks, null, fire, due);
                }
            }
            return Hearth.next(p, tasks, fire, goods, main, share, own, corner);
        }

        private Skill gather(EntityPlayerMPFake p) {
            had = HomeStores.count(p, item);
            // Covered with soil or stones in the end, like one beside a building site, and never so close to a house that it is in the way.
            if (digs) return new PitLoad(tasks.claims(), middle(house), LOAD * loads, Stockpile.this::lacks, new PitPick(tasks));
            return new MaterialTrip(tasks.claims(), p, item, LOAD, house.min(), house.max()).keepOff(VILLAGE).bringing(LOAD * loads).until(actor -> house.near(actor.blockPosition()));
        }

        /** Whoever had fewer stones than everybody keeps brings all of a load out of the pit: with twenty-four less in each of two a third one went for the rest. */
        private int spare(EntityPlayerMPFake p) { return HomeStores.count(p, item) - (digs ? Math.min(had, own(item)) : own(item)); }

        private HomeChest.Gift cargo(EntityPlayerMPFake p) {
            // Nobody has a use for these but a house.
            for (var burnt : Hearth.GOALS.keySet()) if (HomeStores.count(p, burnt) > 0) return new HomeChest.Gift(burnt, Math.min(64, HomeStores.count(p, burnt)));
            // Whoever is in the house with wood leaves the sand there as well.
            if (HomeStores.count(p, "sand") >= SmeltPlan.LEAST) return new HomeChest.Gift("sand", Math.min(64, HomeStores.count(p, "sand")));
            int count = item == null ? 0 : spare(p) - Math.max(0, stays);
            if (count > 0) return new HomeChest.Gift(item, Math.min(64, count));
            // What the fire did not take of it.
            for (var id : due.keySet()) {
                int left = HomeStores.count(p, id) - before.getOrDefault(id, 0);
                if (left >= SmeltPlan.LEAST) return new HomeChest.Gift(id, Math.min(64, left));
            }
            return null;
        }

        /** Half a load is worth the way into the house as well, and so is one that did not get to the fire. */
        @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
            if (failed instanceof KilnVisit || failed instanceof HouseTrip && stays < 0) {
                // One furnace that is taken or behind something, or an empty box. The others go on with what is in the pack.
                return Farm.ready(p);
            }
            // No way to that corner of the house. There may be one to the next.
            if (failed instanceof Walk && steps > 0 && steps < STEPS && corner.next()) return Farm.ready(p);
            steps = STEPS;
            return Farm.ready(p) && cargo(p) != null && visits < VISITS;
        }

        @Override void completed(EntityPlayerMPFake p, Skill child) { tended |= child instanceof KilnVisit; }

        @Override public void stop(EntityPlayerMPFake p) {
            out.remove(this);
            // Something is in the way there. The next one would only carry the same things to and fro.
            if (steps > 0 && share > 0 && !tended) cold = p.level().getServer().getTickCount() + PIT;
            super.stop(p);
        }
    }
}
