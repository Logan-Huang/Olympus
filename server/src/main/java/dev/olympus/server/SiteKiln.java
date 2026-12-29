package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SmeltPlan.Product;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Glass and stone for one building site. A worker fills a furnace, goes back to the wall, and whoever needs the pieces
 * later takes them out. Sixteen pieces burn for 3,200 ticks, which is why nobody waits for them.
 */
final class SiteKiln {
    private SiteKiln() {}

    /** Installations and searches in one job after which a worker leaves it to the furnaces that are there. */
    private static final int ATTEMPTS = 8;
    private static final int ATTENDED = 8;
    /** Longer than a full load burns. */
    private static final int PATIENCE = 4000;
    /** Logs from one way to the trees for the fire. Two would do for this furnace, and the next one would send somebody again. */
    private static final int ARMFUL = 8;

    /**
     * What to do next: an action, or a raw item to gather the usual way, or neither when every furnace is busy and the
     * wall has other work. {@code due} is how many of the item this step stands for, so that the rest of the crew can
     * go on with what is still open.
     */
    record Step(Skill skill, String gather, int count, int due) {
        static final Step LATER = new Step(null, null, 0, 0);
        static Step of(Skill skill, int due) { return skill == null ? LATER : new Step(skill, null, 0, due); }
    }

    /** @param worth how many are worth making as things are, @param most how many of those that are made already may stand here
     * @param lying what the packs at the site hold for the fire
     * @param takes whether this one may take out what is done for its own sake, see {@link FireLeave}
     * @param mates whether others are at work on the house, who can bring the wood for what lies in a furnace without any */
    record Row(int worth, int most, Map<String, Integer> lying, boolean takes, boolean mates) {
        Row(int worth, int most) { this(worth, most, Map.of(), true, true); }
        Row(int worth, int most, Map<String, Integer> lying, boolean mates) { this(worth, most, lying, true, mates); }
        Row only(boolean takes) { return new Row(worth, most, lying, takes, mates); }
    }

    static BlockPos pos(Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }
    static Cell cell(BlockPos p) { return new Cell(p.getX(), p.getY(), p.getZ()); }

    /** What came out of a furnace, or was made of that, in this pack. */
    static int fired(Map<String, Integer> held) { return held.entrySet().stream().filter(e -> handles(e.getKey())).mapToInt(Map.Entry::getValue).sum(); }

    static boolean handles(String item) { return SmeltPlan.product(item) != null; }

    record Charge(String product, String raw, int count, SmeltPlan.Fuel fuel) {
        KilnVisit start(Tasks tasks, KilnLoads.Kiln kiln) {
            return new KilnVisit(tasks, kiln, KilnMenu.fill(tasks.claims().loads, kiln, product, raw, count, fuel));
        }
    }

    /** Only a successful, released visit with a matching receipt can lead to one other load. */
    record YardLoad(KilnLoads.Kiln kiln, Charge charge, boolean second) {
        boolean mayFollow(KilnLoads loads, Cell site, Skill.Outcome outcome) {
            return !second && outcome == Skill.Outcome.SUCCESS && loads.at(kiln.at) == kiln
                    && site.equals(loads.site(kiln.at)) && !loads.visited(kiln.at)
                    && charge.product().equals(kiln.product()) && charge.count() == kiln.total();
        }

        boolean distinct(Cell at, String product) {
            return !kiln.at.equals(at) && !charge.product().equals(product);
        }
    }

    /** One immediately payable load. Leave direct building stock and needed boards in the pack. */
    static Charge readyCharge(SupplyPlan plan, Map<String, Integer> held, Map<String, Integer> fuels,
                              Map<String, Integer> due, Predicate<String> open) {
        var inputs = new HashMap<String, Integer>();
        held.forEach((id, count) -> {
            int spare = count - due.getOrDefault(id, 0);
            if (spare > 0 && SmeltPlan.smelted(id) != null) inputs.put(id, spare);
        });
        var available = new HashMap<>(fuels);
        available.keySet().removeIf(id -> keepFuel(id, item -> due.getOrDefault(item, 0) > 0));
        if (inputs.isEmpty() || available.isEmpty()) return null;
        var load = plan.next(inputs, l -> l.work() == SupplyPlan.Work.SMELT && l.count() > 0
                && handles(l.item()) && open.test(l.item())
                && SmeltPlan.fuel(Math.min(l.count(), SmeltPlan.LEAST), available, id -> false).isPresent());
        if (load == null) return null;
        var product = SmeltPlan.product(load.item());
        var raw = product.raw().stream().max(java.util.Comparator.comparingInt(id -> inputs.getOrDefault(id, 0))).orElseThrow();
        int count = Math.min(SmeltPlan.MOST, Math.min(load.count(), inputs.getOrDefault(raw, 0)));
        var fuel = SmeltPlan.fuel(count, available, id -> false).orElse(null);
        if (fuel == null && count > SmeltPlan.LEAST) {
            count = SmeltPlan.LEAST;
            fuel = SmeltPlan.fuel(count, available, id -> false).orElse(null);
        }
        return fuel == null ? null : new Charge(product.id(), raw, count, fuel);
    }

    /** How many of this item lie in the furnaces of the site and are not ready to be collected. */
    static int smelting(Claims claims, BlockPos site, String item, int now) {
        var product = SmeltPlan.product(item);
        return product == null ? 0 : product.items(burning(claims, site, item, now));
    }

    /** The smelted pieces for this item that lie there. */
    static int burning(Claims claims, BlockPos site, String item, int now) {
        var product = SmeltPlan.product(item);
        return product == null ? 0 : claims.loads.smelting(cell(site), product.id(), now);
    }

    /**
     * The next step toward an item, or null when this material does not come out of a furnace or the worker already
     * holds enough of the smelted pieces to craft it. {@code outstanding} and {@code held} are the
     * crew's own counts of the item, {@code burning} are the pieces for it in the furnaces, and {@code crew} tells how much of a raw material teammates carry or are bringing.
     * {@code needed} names what the plan still needs, so that it is not burnt. {@code row} is how many furnaces the
     * site has a use for.
     */
    static Step step(Tasks tasks, Agent agent, EntityPlayerMPFake p, BlockPos site, String item, int outstanding, int held,
                     int burning, int attempts, ToIntFunction<String> crew, Predicate<String> needed, Row row) {
        var product = SmeltPlan.product(item);
        if (product == null || p.level().dimension() != Level.OVERWORLD || !Farm.ready(p)) return null;
        var pack = SchematicSupply.held(p);
        int own = fired(item, product, pack);
        // Enough for one turn of the recipe. Stairs take six stones, bricks four.
        if (own >= product.in()) return null;
        // A shared cutter may be outside hand reach. Let Stonecutting.step walk to it
        // for one block instead of firing the full six-block bench recipe.
        if (item.equals("brick_wall") && attempts < 6 && SchematicRecipes.cut(item, pack) != null
                && Stonecutting.station(p, pack) == CutPlan.Station.STANDING) return null;
        int now = p.level().getServer().getTickCount();
        var loads = tasks.claims().loads;
        var home = cell(site);
        var here = cell(p.blockPosition());
        // The crew shares what it has before it burns more.
        if (attempts < 6 && agent != null) {
            int due = Math.min(64, outstanding - held - product.items(burning));
            var visit = withdraw(tasks, agent, p, item, due);
            if (visit != null) return Step.of(visit, due);
        }
        learn(tasks, p, site, now);
        var ripe = loads.ripe(home, product.id(), here, own, now);
        // Some are done, and others are on their way to them or will be. This one puts in what it has, and nobody goes out for raw ones.
        boolean leaves = ripe != null && !row.takes();
        if (leaves) ripe = null;
        int open = SmeltPlan.open(product, outstanding, held, burning) - own;
        // Nobody puts sixteen into one while the others are about to run empty.
        int share = loads.share(home, product.id(), open, now);
        boolean gives = loads.gives(home, product.id(), row.lying().getOrDefault("cobblestone", 0), now);
        int price = SmeltPlan.price(loads.hurried(home, product.id()), loads.count(home, now));
        boolean pays = loads.count(home, now) < row.worth() && !Workshop.waiting(tasks.claims(), p, true)
                && (pack.containsKey("furnace") || pack.getOrDefault("cobblestone", 0) >= price);
        if (ripe != null && (gives || !loads.fillsFirst(home, product.id(), ripe, here, Math.min(open, raw(pack, product)), pays, share, now))) return room(p, product.id(), ripe.ready(now))
                ? Step.of(new KilnVisit(tasks, ripe, KilnMenu.empty(loads, ripe)), product.items(own + ripe.total())) : Step.LATER;
        // Somebody has left the raw pieces and had no wood for them.
        var dark = loads.dark(home, pack::containsKey, here, now);
        if (dark != null && light(tasks, p, dark, needed, now) instanceof Skill light) return Step.of(light, dark.product().equals(product.id()) ? product.items(dark.total()) : 0);
        // A furnace in the pack is of use to whoever has stones, also when this one has none or too few, and so are the other three. At a lodge of
        // the 25th somebody made four and gave two of them away one by one.
        boolean ground = !groundless(tasks, p, site);
        if (ground && raw(pack, product) < SPARK && pack.containsKey("furnace") && loads.hurried(home, product.id())
                && loads.install(home, p.getUUID(), row.most(), now, true))
            return Step.of(place(tasks, p, home, here, attempts), 0);

        if (gives) return Step.LATER;
        int batch = Math.min(open, SmeltPlan.batch(product, outstanding, held, burning, row.most()));
        if (batch < 1) return Step.LATER;
        String raw = product.raw().stream().max(java.util.Comparator.comparingInt(id -> pack.getOrDefault(id, 0))).orElseThrow();
        int have = pack.getOrDefault(raw, 0);
        if (product.id().equals("glass")) {
            int load = SchematicMaterials.glassLoad(open, product.raw(), pack);
            if (load > 0) batch = load;
        }
        // Fire a payable clay pickup before gathering again. A worker still looking for
        // clay must leave installation permits for the workers who already have it.
        boolean needsClay = false;
        if (product.id().equals("brick")) {
            int load = brickLoad(product, batch, have, own);
            if (load > 0) batch = load;
            else needsClay = true;
        }
        var kiln = loads.free(home, here, now);
        boolean rock = product.raw().contains("cobblestone"), carries = pack.containsKey("furnace");
        // An empty one in the pack counts as well.
        int standing = loads.count(home, now), empty = loads.empty(home, now) + pack.getOrDefault("furnace", 0);
        // The wall waits. What stays in the pack goes into the next furnace, one that stands here or one that it pays for. Without wood as well: at a lodge
        // the first sixteen stones lay in one furnace for 3,200 ticks and the seventeenth in the other.
        int whole = batch;
        if (loads.hurried(home, product.id())) {
            boolean more = rock && standing < row.worth() && have >= SmeltPlan.LEAST + price + (kiln == null && !carries ? SmeltPlan.ROCK : 0);
            batch = !more && SmeltPlan.crowded(row.lying().getOrDefault(raw, 0), empty, row.worth() - standing) ? SmeltPlan.full(open, product, have, empty, standing)
                    : Math.min(SmeltPlan.split(batch, product, have, empty, more), SmeltPlan.last(open, product, standing));
        }
        batch = Math.min(batch, share);
        // The wall waits, and there is no wood in the pack or no furnace that is free: the pieces go in all the same. Two stand at a furnace one
        // after the other then, and nobody waits for the other one or carries the stones to the trees and back. Somebody alone who is too hurt or hungry
        // for the way to the trees keeps them.
        boolean makes = ground && (carries || pack.getOrDefault("cobblestone", 0) >= price);
        if (have > 0 && loads.hurried(home, product.id()) && (row.mates() || SchematicSupply.fieldReady(p)) && (kiln == null ? !makes || loads.count(home, now) >= row.most()
                : logs(p) == 0 && SmeltPlan.lit(Math.min(batch, have), product.unit(), fuels(p), needed) == 0)) {
            // A coal's worth into each, and only when there is no other furnace more on top.
            int most = Math.min(SmeltPlan.LEAST, share);
            var onto = loads.adds(home, product.id(), most, now);
            if (onto == null) onto = kiln;
            if (onto == null) {
                // Sixteen on top of each other burn for 3,200 ticks. At a lodge of the 25th six loads of sand went on top of others while five
                // furnaces stood there with stones that were done, and the wall waited for the last panes until 9,800.
                var done = loads.done(home, here, now);
                if (done != null && room(p, done.product(), done.total())) return Step.of(new KilnVisit(tasks, done, KilnMenu.empty(loads, done)), product.items(batch));
                if (makeRoom(tasks, p, home, product.id(), here, now) instanceof Skill clear) return Step.of(clear, product.items(batch));
            }
            if (onto == null) onto = loads.adds(home, product.id(), most = Math.min(SmeltPlan.MOST, share), now);
            int pieces = onto == null ? 0 : SmeltPlan.unlit(product, have, open, onto.raw(now), onto == kiln ? Math.min(share, Math.max(batch, SmeltPlan.LEAST)) : most);
            if (pieces > 0) {
                // Its wood goes under them at once, and under what lies there already.
                var fuel = wood(fuels(p), onto, onto.cold() + pieces, needed, now);
                return Step.of(new KilnVisit(tasks, onto, KilnMenu.lay(loads, onto, product.id(), raw, pieces, fuel)), product.items(own + pieces));
            }
        }
        if (kiln != null || needsClay) loads.installed(p.getUUID());
        // Nobody goes to the woods for a bench to smelt the last handful while a furnace of the site is about to be empty.
        boolean wait = kiln == null && Math.min(whole, share) < SmeltPlan.LEAST && loads.soon(home, p.getUUID(), now) && !bench(tasks, p, pack);
        // Stones pay for one more furnace only when enough of them are left to fill it. With sand nobody fetches some while others here have them.
        boolean install = ground && kiln == null && !needsClay && !wait && attempts < ATTEMPTS && (carries || (rock ? loads.count(home, now) == 0 || have >= price
                : FireKit.makes(loads.count(home, now), pack.getOrDefault("cobblestone", 0), row.lying().getOrDefault("cobblestone", 0))))
                && loads.install(home, p.getUUID(), carries ? row.most() : row.worth(), now, carries);
        // A furnace costs eight stones more.
        int extra = install && rock && !carries ? SmeltPlan.ROCK : 0;
        // A trip for sand can take a day. Nobody leaves for what the crew has in its packs or is bringing already, unless
        // those who have it do nothing with it. The trip stands for the raw pieces and not for the item, so that everybody
        // who does have some goes on.
        if (have < batch && (have < product.unit() || have < SmeltPlan.LEAST && attempts < 3)) {
            int others = loads.idle(home, now) > PATIENCE ? 0 : product.raw().stream().mapToInt(crew).sum();
            int missing = open + extra - have - others;
            if (missing > 0 && !leaves) {
                int count = Math.min(64, have + Math.max(missing, SmeltPlan.LEAST));
                // What goes in may come out of a furnace itself, as the bricks do that are to be cracked.
                var before = SmeltPlan.product(raw) == null ? null
                        : step(tasks, agent, p, site, raw, count, have, burning(tasks.claims(), site, raw, now), attempts, crew, needed, row);
                if (before != null) return before;
                // Whoever looks for clay takes a hill of terracotta as well.
                boolean bank = raw.equals("clay") && have == 0 && pack.getOrDefault("clay_ball", 0) < 4;
                return new Step(null, bank ? "terracotta" : raw, count, 0);
            }
            if (have < product.unit()) return Step.LATER;
        }
        batch = Math.min(batch, have < batch ? have / product.unit() * product.unit() : batch);

        if (kiln == null) {
            // Any finished load makes room, also one that this worker does not need.
            var other = row.takes() && loads.ripe(home, null, here, now) instanceof KilnLoads.Kiln ripest ? ripest : loads.done(home, here, now);
            if (other != null && room(p, other.product() == null ? product.id() : other.product(), Math.max(1, other.ready(now))))
                return Step.of(new KilnVisit(tasks, other, KilnMenu.empty(loads, other)), product.items(batch));
            if (makeRoom(tasks, p, home, product.id(), here, now) instanceof Skill clear) return Step.of(clear, product.items(batch));
            if (install) return pack.containsKey("furnace") ? Step.of(place(tasks, p, home, here, attempts), product.items(batch))
                    : new Step(null, "furnace", furnaces(have + SmeltPlan.ROCK + SmeltPlan.LEAST - price, batch, row.worth() - loads.count(home, now), rock), product.items(batch));
            return loads.count(home, now) > 0 ? Step.LATER : attended(tasks, p, product, batch);
        }
        // What the pack can light burns now. The rest gets its wood afterwards.
        Predicate<String> kept = id -> keepFuel(id, needed);
        int lit = SmeltPlan.lit(batch, product.unit(), fuels(p), kept);
        if (lit > 0) batch = SmeltPlan.fours(product, lit);
        var fuel = SmeltPlan.fuel(batch, fuels(p), kept).orElse(null);
        // Wood for everything in the pack in one go, and not for one furnace after the other.
        if (fuel == null || fuel.id().endsWith("_planks") && keepFuel(fuel.id(), needed) && p.getInventory().getFreeSlot() >= 0) {
            int pieces = Math.clamp(have, batch, 64);
            if (fuel == null && attempts < 6 && agent != null) {
                var coal = withdraw(tasks, agent, p, "coal", Math.ceilDiv(pieces, SmeltPlan.LEAST));
                if (coal != null) return Step.of(coal, product.items(batch));
            }
            var cut = fuelBoards(pack, batch, pieces, needed);
            if (cut != null && (fuel == null || !keepFuel(cut.output(), needed))) return Step.of(tasks.craft(cut), product.items(batch));
            if (fuel == null) return Step.of(SchematicSupply.boards(tasks, p, 0, Math.max(Math.ceilDiv(SmeltPlan.boards(pieces), 4), ARMFUL)), product.items(batch));
        }
        return Step.of(new KilnVisit(tasks, kiln, KilnMenu.fill(loads, kiln, product.id(), raw, batch, fuel)), product.items(own + batch));
    }

    /**
     * Sets the furnace in the pack down, at the others of the site or at the house. It is made at any bench on the way, and at a lodge of the
     * 25th two stood at one forty blocks off from the rest, for everybody to walk to three times. Nor does anybody ask a spot twice that had no ground
     * for it, on a slope or at the water, while others of the site stand somewhere.
     */
    private static Skill place(Tasks tasks, EntityPlayerMPFake p, Cell home, Cell here, int attempts) {
        var way = over(tasks, p, home, here, attempts);
        return way != null ? way : Workshop.siteFurnace(tasks, p);
    }

    /** Over to where the furnaces of the site stand or will stand, or null when this one is there or has tried often enough. */
    private static Skill over(Tasks tasks, EntityPlayerMPFake p, Cell home, Cell here, int attempts) {
        var loads = tasks.claims().loads;
        // Whoever looks for a place stands at the others for that. From the far side of the yard a place on that side was always the nearest.
        boolean near = loads.beside(home, here, ROW);
        if ((!near && attempts < ATTEMPTS / 2 || Workshop.waiting(tasks.claims(), p, true)) && loads.row(home, here) instanceof KilnLoads.Kiln others) return new RowWalk(loads, home, others);
        if (near || attempts >= ATTEMPTS / 2) return null;
        // The first one goes where there is room for all of them. The others come after it.
        if (ground(tasks.claims(), p, home, here) instanceof Cell ground)
            return Math.max(Math.abs(ground.x() - here.x()), Math.abs(ground.z() - here.z())) > 1 ? new Walk(pos(ground), 1) : null;
        // Whoever comes in over a slope behind the house sees no such ground from there. They go on to the side where it is open and look again.
        if (tasks.claims().openSide(p.getUUID()) instanceof BlockPos open && !open.closerThan(p.blockPosition(), OPEN)) return new Walk(open, OPEN / 2.0);
        return Math.max(Math.abs(home.x() - here.x()), Math.abs(home.z() - here.z())) > TOGETHER ? new Walk(pos(home), TOGETHER / 2.0) : null;
    }

    /** Blocks from a crafting table to whoever makes a furnace, or to the furnaces of the site. With a log in the pack nobody walks further for one. */
    private static final int BENCH = 8;

    /** Whether this table is close enough for somebody who has the wood for another one. */
    static boolean handy(KilnLoads loads, Cell site, Cell from, Cell table) {
        return Math.hypot(table.x() - from.x(), table.z() - from.z()) <= BENCH || loads.beside(site, table, BENCH);
    }

    /** This pack holds a crafting table, or the wood for one. */
    static boolean benches(Map<String, Integer> held) { return held.getOrDefault("crafting_table", 0) > 0 || CraftPlan.tableWood(held); }

    /**
     * Before somebody makes a furnace: over to the others of the site, when the only table stands far from there and the pack holds the wood for one. It goes down
     * beside the furnaces, and the next ones use it. At two lodges of the 26th the table stood 11 to 27 blocks off, and thirteen loads of stones took 365 ticks
     * each to become a furnace, 140 where one stood at the row. Null when there is a table, or no wood for one.
     */
    static Skill toBench(Tasks tasks, EntityPlayerMPFake p, BlockPos site, int attempts) {
        if (!benches(SchematicSupply.held(p)) || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null || tasks.claims().loads.beside(cell(site), cell(p.blockPosition()), ROW)
                || Workshop.known(tasks.claims(), p, false, false).anyMatch(at -> handy(tasks.claims().loads, cell(site), cell(p.blockPosition()), cell(at)))) return null;
        return over(tasks, p, cell(site), cell(p.blockPosition()), attempts);
    }

    private static Cell ground(Claims claims, EntityPlayerMPFake p, Cell home, Cell here) {
        return claims.loads.ground(home, here, p.level().getServer().getTickCount(), () -> {
            var at = claims.kilnGround(p);
            Olympus.LOG.info("event=kiln_ground agent={} from={} at={}", p.getScoreboardName(), pos(here).toShortString(), at == null ? "none" : pos(at).toShortString());
            return at;
        });
    }

    /** Blocks from the open side of the house from which the ground there is in sight. */
    private static final int OPEN = 4;
    /** Blocks from one furnace of a site to the next at most, unless there is no ground for it. */
    private static final int TOGETHER = 16;
    /** Blocks from a furnace of the row from which the next place is in sight. */
    private static final int ROW = 6;

    /**
     * What keeps this pack from doing anything at the furnaces for an item, as far as that is known without going there. The same
     * questions as in {@link #step}, and it changes nothing.
     *
     * @param most furnaces that may stand here
     * @return the raw material that somebody has to bring first, an empty text while the others have enough of it, or null when there is work
     */
    static String lacks(KilnLoads loads, Cell home, Cell here, String item, Map<String, Integer> pack, int outstanding, int held, int burning,
                        ToIntFunction<String> crew, int most, int now) {
        var product = SmeltPlan.product(item);
        if (product == null) return null;
        int own = item.equals(product.id()) ? 0 : pack.getOrDefault(product.id(), 0);
        int have = product.raw().stream().mapToInt(raw -> pack.getOrDefault(raw, 0)).max().orElse(0);
        if (own >= product.in() || have >= product.unit() || loads.ripe(home, product.id(), here, own, now) != null) return null;
        // Raw pieces that wait for wood. And while the wall waits, a few stones or a furnace of its own are of use as well.
        if (fuelled(pack) && loads.dark(home, pack::containsKey, here, now) != null) return null;
        if (loads.hurried(home, product.id()) && (have > 0 || pack.containsKey("furnace") && loads.empty(home, now) == 0)) return null;
        int open = SmeltPlan.open(product, outstanding, held, burning) - own;
        if (Math.min(open, SmeltPlan.batch(product, outstanding, held, burning, most)) < 1) return "";
        // The first furnace costs stones as well.
        if (product.raw().contains("cobblestone") && loads.count(home, now) == 0) return null;
        int others = loads.idle(home, now) > PATIENCE ? 0 : product.raw().stream().mapToInt(crew).sum();
        if (open <= have + others) return "";
        // What comes out of a furnace itself, or out of a hill of terracotta, is work here as well.
        String raw = product.raw().getFirst();
        return SmeltPlan.product(raw) != null || raw.equals("clay") ? null : raw;
    }

    /** The wall takes brick blocks. Only unfired work is still due, and blocks cannot pay for a pot. */
    static int fired(String item, Product product, Map<String, Integer> pack) {
        if (item.equals(product.id())) return 0;
        int loose = pack.getOrDefault(product.id(), 0);
        return item.equals("brick_wall") ? loose + product.unit() * pack.getOrDefault("bricks", 0) : loose;
    }

    /** A partial load should finish a whole brick block, including loose bricks already in the pack. */
    static int brickLoad(Product product, int batch, int clay, int loose) {
        if (clay >= batch) return batch;
        return Math.max(0, clay - (clay + loose) % product.unit());
    }

    /** A furnace or a bench is in the pack or close by, or wood for one. */
    static boolean bench(Tasks tasks, EntityPlayerMPFake p, Map<String, Integer> pack) {
        return pack.containsKey("furnace") || benches(pack) || Workshop.visible(p, Blocks.CRAFTING_TABLE) != null || Workshop.shared(tasks.claims(), p, false) != null;
    }

    /** Furnaces for one visit to the bench: as many as this pack can fill and the site still wants, four at most. Rock pays for both. */
    static int furnaces(int have, int batch, int wanted, boolean rock) {
        return Math.clamp(Math.min(wanted, have / ((rock ? SmeltPlan.ROCK : 0) + Math.max(1, batch))), 1, 4);
    }

    /**
     * This step is a way for sand or stone to burn, and furnaces have been in use lately. Then nobody is asked for theirs. Any pack will
     * do for the fire, and two who meet for it leave the furnace empty meanwhile.
     */
    static boolean burns(Claims claims, BlockPos site, Step step, int now) {
        return step != null && step.gather() != null && !step.gather().equals("furnace") && claims.loads.idle(cell(site), now) <= PATIENCE;
    }

    /** Pieces that somebody at least lights in one go: one brick's worth. */
    private static final int SPARK = 4;

    private static int logs(EntityPlayerMPFake p) {
        return MenuActions.inventory(p).stream().filter(s -> CraftPlan.logFamily(s.id()) != null).mapToInt(CraftPlan.Stack::count).sum();
    }

    /** Whether this pack lights a few pieces, as it is or after a cut of its logs. */
    static boolean kindles(Map<String, Integer> held) {
        return held.entrySet().stream().anyMatch(e -> e.getValue() > 0 && (e.getKey().equals("coal") || e.getKey().equals("charcoal") || CraftPlan.logFamily(e.getKey()) != null
                || e.getKey().endsWith("_planks") && e.getValue() >= SmeltPlan.boards(SPARK)));
    }

    /** The fuel out of this pack for so many pieces in this furnace, or for as many as it has some for. Null when it has none. Tries at most sixteen sizes. */
    private static SmeltPlan.Fuel wood(Map<String, Integer> fuels, KilnLoads.Kiln kiln, int cold, Predicate<String> needed, int now) {
        if (kiln.takes(now) != null) fuels.keySet().retainAll(java.util.Set.of(kiln.takes(now)));
        for (int pieces = cold; pieces >= Math.min(SPARK, cold); pieces--)
            if (SmeltPlan.fuel(pieces, fuels, needed).orElse(null) instanceof SmeltPlan.Fuel fuel) return fuel;
        return null;
    }

    /** Wood under what lies in this furnace, for all of it or for as much as the pack has. Null when it has none. */
    private static Skill light(Tasks tasks, EntityPlayerMPFake p, KilnLoads.Kiln kiln, Predicate<String> needed, int now) {
        if (wood(fuels(p), kiln, kiln.cold(), needed, now) instanceof SmeltPlan.Fuel fuel) return new KilnVisit(tasks, kiln, KilnMenu.light(tasks.claims().loads, kiln, fuel));
        int logs = logs(p);
        return logs == 0 ? null : tasks.craft("planks", Math.min(Math.ceilDiv(SmeltPlan.boards(kiln.cold()), 4), logs));
    }

    /** Without a load size, look for one coal's worth as before. */
    static boolean fuelled(Map<String, Integer> held) {
        return fuelled(held, SmeltPlan.LEAST);
    }

    /** A short load needs fewer boards of one kind. The actual batch is priced again at the furnace. */
    static boolean fuelled(Map<String, Integer> held, int pieces) {
        if (pieces < 1) return false;
        int boards = SmeltPlan.boards(Math.min(pieces, SmeltPlan.LEAST));
        return held.entrySet().stream().anyMatch(e -> e.getValue() > 0 && (e.getKey().equals("coal") || e.getKey().equals("charcoal")
                || burns(CraftPlan.logFamily(e.getKey()))
                || e.getValue() >= boards && e.getKey().endsWith("_planks") && burns(StudioTimber.species(e.getKey()))));
    }

    private static boolean burns(String wood) {
        return wood != null && !wood.equals("crimson") && !wood.equals("warped");
    }

    /**
     * What to ask the others for to light so many pieces, from the largest thing that one pack can spare of each kind. Boards
     * first, since they burn as they are, and the fullest pack first. Enough for one coal's worth of pieces is worth the stop.
     */
    static List<Map.Entry<String, Integer>> wood(Map<String, Integer> spare, int pieces) {
        return spare.entrySet().stream().map(e -> {
            boolean boards = e.getKey().endsWith("_planks");
            int need = SmeltPlan.boards(pieces), least = SmeltPlan.boards(Math.min(pieces, SmeltPlan.LEAST));
            return e.getValue() < (boards ? least : Math.ceilDiv(least, 4)) ? null : Map.entry(e.getKey(), boards ? need : Math.ceilDiv(need, 4));
        }).filter(java.util.Objects::nonNull).sorted(java.util.Comparator.comparing((Map.Entry<String, Integer> e) -> !e.getKey().endsWith("_planks"))
                .thenComparing(e -> -Math.min(e.getValue(), spare.get(e.getKey()))).thenComparing(Map.Entry::getKey)).toList();
    }

    /**
     * Pieces of a load that nothing in this pack burns, for whoever is about to fetch it. Four lodges of the 25th: whoever came home
     * with stone and six boards had a fire after some hundred ticks, and all others walked to the grove for some 2,500 with the stone
     * in the pack. Half of the rock becomes the furnaces round the other half.
     * @param burnt pieces of it that the house takes through the fire
     */
    static int unlit(Map<String, Integer> held, String raw, int count, int burnt) {
        int pieces = Math.min(burnt, "stone".equals(SmeltPlan.smelted(raw)) ? count * SmeltPlan.LEAST / (SmeltPlan.LEAST + SmeltPlan.ROCK) : count);
        pieces -= burning(held);
        return pieces < SmeltPlan.LEAST ? 0 : Math.min(pieces, 32);
    }

    /** What the wall waits for out of the fire, or what one more furnace is worth making for, see {@link KilnLoads#first}. Null when it is nothing. */
    static String hurried(Tasks tasks, BlockPos site) { return tasks.claims().loads.first(cell(site), false); }

    /** The same for somebody who has come with this pack. */
    static String hurried(Tasks tasks, BlockPos site, Map<String, Integer> held) {
        return tasks.claims().loads.first(cell(site), held.getOrDefault("cobblestone", 0) >= SPARK);
    }

    /**
     * Somebody with a furnace was told a moment ago that there is no ground for it here, and no others of the site stand where there may be some. Another try before
     * the pause is over ends the same way. In a house of the 26th one of them asked 106 times in 28 seconds and laid nothing. One look over the furnaces of the site.
     */
    static boolean groundless(Tasks tasks, EntityPlayerMPFake p, BlockPos site) {
        var loads = tasks.claims().loads;
        Cell home = cell(site), here = cell(p.blockPosition());
        // At the others already, and no place there. The far end of the row is no better, and the way to it and back took as long as three loads.
        return Workshop.waiting(tasks.claims(), p, true) && (loads.beside(home, here, ROW) || loads.row(home, here) == null);
    }

    /** Pieces in a pack that go into a furnace. */
    static int raw(Map<String, Integer> held) {
        return held.entrySet().stream().filter(e -> SmeltPlan.smelted(e.getKey()) != null).mapToInt(Map.Entry::getValue).sum();
    }

    /** Those that this product is made of. The sand of a plot lies in every pack, whether the house takes glass or not. */
    static int raw(Map<String, Integer> held, SmeltPlan.Product product) { return product.raw().stream().mapToInt(id -> held.getOrDefault(id, 0)).sum(); }

    /** Pieces that the coal, the boards and the logs of a pack burn. */
    private static int burning(Map<String, Integer> held) {
        return held.entrySet().stream().mapToInt(e -> e.getKey().equals("coal") || e.getKey().equals("charcoal") ? e.getValue() * SmeltPlan.LEAST
                : e.getValue() * ToolWood.worth(e.getKey()) * 3 / 2).sum();
    }

    /**
     * Fuel or furnaces in a pack beyond what its own rock and sand take. Of the furnaces those stay that this pack fills. At a lodge of the
     * 25th somebody with 67 stones and wood gave two away first, and had its own fire 1,500 ticks later. Whether there is wood does not matter,
     * since the pieces go in without it and mates light them. In five lodges of the 26th everybody who was asked for a furnace had 10 to 58
     * stones and next to no wood, and walked up to 217 ticks away from the row to hand it over.
     */
    static int spare(Map<String, Integer> held, String item) {
        int raw = raw(held);
        int own = switch (item) {
            case "coal" -> Math.ceilDiv(raw, SmeltPlan.LEAST);
            // Whoever has sand and no wood yet is about to ask for some.
            case "furnace" -> Math.max(raw > held.getOrDefault("cobblestone", 0) ? 1 : 0, raw / SmeltPlan.LEAST);
            default -> item.endsWith("_planks") ? SmeltPlan.boards(raw) : Math.ceilDiv(SmeltPlan.boards(raw), 4);
        };
        return Math.max(0, held.getOrDefault(item, 0) - own);
    }

    /** Take up a furnace of the crew that this worker sees and the crew does not know of, as after a restart. */
    private static void learn(Tasks tasks, EntityPlayerMPFake p, BlockPos site, int now) {
        var claims = tasks.claims();
        var at = Workshop.visible(p, Blocks.FURNACE, pos -> !claims.loads.known(cell(pos)) && FieldKilns.crews(p.level(), pos));
        if (at == null) return;
        claims.loads.learn(cell(at), cell(site), cell(p.blockPosition()), FieldKilns.left(p.level(), at), now);
        // Taken up means taken down again, like one that was set up in this session.
        claims.kilns.adopted(p, at);
    }

    /** No place for a furnace of the crew. One that somebody else built is used only while the worker stands beside it. */
    private static Step attended(Tasks tasks, EntityPlayerMPFake p, Product product, int batch) {
        var at = Workshop.visible(p, Blocks.FURNACE, pos -> !FieldKilns.crews(p.level(), pos)
                && !p.level().getBlockState(pos).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT));
        return at == null ? Step.LATER : Step.of(tasks.smelt(product.id(), Math.min(ATTENDED, batch), at), product.items(batch));
    }

    /** The bill names posts and finished cuts, even when it never names their planks. */
    static boolean keepFuel(String id, Predicate<String> needed) {
        if (needed.test(id)) return true;
        if (!id.endsWith("_planks")) return false;
        String wood = StudioTimber.species(id), log = StudioTimber.log(wood);
        if (needed.test(log) || needed.test("stripped_" + log)) return true;
        for (var cut : List.of("_wood", "_stairs", "_slab", "_fence", "_fence_gate", "_door", "_trapdoor", "_sign", "_button", "_pressure_plate"))
            if (needed.test(wood + cut)) return true;
        return false;
    }

    /** One kind must cover the batch. Cut ahead for the pack only with wood the house can spare. */
    static FrameKit.Batch fuelBoards(Map<String, Integer> pack, int batch, int pieces, Predicate<String> needed) {
        var logs = new HashMap<String, Integer>();
        pack.forEach((id, count) -> {
            String wood = CraftPlan.logFamily(id);
            if (burns(wood)) logs.merge(wood, count, Integer::sum);
        });
        FrameKit.Batch fallback = null;
        for (var wood : CraftPlan.woods()) {
            int have = logs.getOrDefault(wood, 0);
            if (have == 0) continue;
            String id = wood + "_planks";
            int boards = pack.getOrDefault(id, 0), perLog = wood.equals("bamboo") ? 2 : 4;
            int cuts = Math.ceilDiv(SmeltPlan.boards(batch) - boards, perLog);
            if (cuts <= 0 || cuts > have) continue;
            if (!keepFuel(id, needed))
                return new FrameKit.Batch("planks", id, Math.min(have, Math.ceilDiv(SmeltPlan.boards(pieces) - boards, perLog)), Map.of());
            if (fallback == null || cuts < fallback.times()) fallback = new FrameKit.Batch("planks", id, cuts, Map.of());
        }
        return fallback;
    }

    private static Skill withdraw(Tasks tasks, Agent agent, EntityPlayerMPFake p, String item, int count) {
        return count < 1 ? null : tasks.furnishings.withdraw(agent, p, tasks, new HashSet<BlockPos>(), new StockRun.Need(0, 0, item, count));
    }

    /** The next furnace of the row for somebody who is there already, see {@link KilnLoads#along}. Null when nothing is done close by or it has no room. */
    static KilnVisit along(Tasks tasks, EntityPlayerMPFake p, BlockPos site, java.util.Set<Cell> seen, Cell round) {
        var kiln = next(tasks, p, site, seen, round, false);
        return kiln == null ? null : new KilnVisit(tasks, kiln, KilnMenu.row(tasks.claims().loads, kiln));
    }

    /**
     * All of the row on one way, for whoever has nothing left to put in. Raw pieces that somebody has left without wood are lit on the same way when this pack
     * has some for them.
     * @param round where the furnaces are, or null on the way there: those round the nearest one that is worth it
     */
    static KilnVisit sweep(Tasks tasks, EntityPlayerMPFake p, BlockPos site, java.util.Set<Cell> seen, Cell round, Predicate<String> needed) {
        int now = p.level().getServer().getTickCount();
        var loads = tasks.claims().loads;
        var here = cell(p.blockPosition());
        if (round == null && loads.ripe(cell(site), null, here, now) instanceof KilnLoads.Kiln ripe) round = ripe.at;
        if (round == null) return null;
        var held = SchematicSupply.held(p);
        var kiln = next(tasks, p, site, seen, round, true);
        var dark = loads.owed(cell(site), held) ? null : loads.dark(cell(site), held::containsKey, here, now);
        var fuel = dark == null || !loads.close(dark, round) ? null : wood(fuels(p), dark, dark.cold(), needed, now);
        if (fuel != null && (kiln == null || KilnLoads.sweep(here, List.of(kiln, dark)).compare(dark, kiln) < 0)) return new KilnVisit(tasks, dark, KilnMenu.light(loads, dark, fuel));
        return kiln == null ? null : new KilnVisit(tasks, kiln, KilnMenu.row(loads, kiln));
    }

    private static KilnLoads.Kiln next(Tasks tasks, EntityPlayerMPFake p, BlockPos site, java.util.Set<Cell> seen, Cell round, boolean sweep) {
        int now = p.level().getServer().getTickCount();
        var loads = tasks.claims().loads;
        var pack = SchematicSupply.held(p);
        if (loads.owed(cell(site), pack)) return null;
        return loads.along(cell(site), seen, pack, cell(p.blockPosition()), round, sweep, kiln -> room(p, kiln.product(), kiln.ready(now)), now);
    }

    /** For the log: what lies done where somebody goes away from the furnaces, and whether the wall has enough of it or the pack no room. One look at each furnace. */
    static void passes(Tasks tasks, EntityPlayerMPFake p, String agent, BlockPos site) {
        var here = cell(p.blockPosition());
        String left = tasks.claims().loads.passed(cell(site), here, p.level().getServer().getTickCount());
        if (left.isEmpty()) return;
        var pack = SchematicSupply.held(p);
        Olympus.LOG.info("event=kiln_passed agent={} at={} done=\"{}\" stone={} glass={} room={}/{}", agent, p.blockPosition().toShortString(), left,
                pack.getOrDefault("stone", 0), pack.getOrDefault("glass", 0), room(p, "stone", 1), room(p, "glass", 1));
    }

    /** Whether somebody with this pack takes along what is done in this furnace, or lights what lies in it without wood. */
    static boolean handles(EntityPlayerMPFake p, KilnLoads.Kiln kiln, int now) {
        return kiln.product() != null && (kiln.ready(now) > 0 ? room(p, kiln.product(), kiln.ready(now)) : kindles(SchematicSupply.held(p)));
    }

    /** What of an item the burnt pieces in this pack and those in the next furnace are good for. */
    static int due(EntityPlayerMPFake p, String item, KilnVisit next) {
        var product = SmeltPlan.product(item);
        if (product == null) return 0;
        int own = item.equals(product.id()) ? 0 : SchematicSupply.held(p).getOrDefault(product.id(), 0);
        return product.items(own + next.pieces(product.id()));
    }

    /** Takes unlit stones that the house does not need out of a furnace, see {@link KilnLoads#stale}. The raw ones and the finished ones have to fit into the pack. */
    private static Skill makeRoom(Tasks tasks, EntityPlayerMPFake p, Cell home, String product, Cell here, int now) {
        var loads = tasks.claims().loads;
        var kiln = loads.hurried(home, product) ? loads.stale(home, product, here, now) : null;
        return kiln != null && p.getInventory().getFreeSlot() >= 0 && room(p, kiln.product(), kiln.total()) ? new KilnVisit(tasks, kiln, KilnMenu.clear(loads, kiln)) : null;
    }

    private static boolean room(EntityPlayerMPFake p, String item, int count) {
        return MenuActions.hasRoom(p, new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item)), Math.clamp(count, 1, 64)));
    }

    static Map<String, Integer> fuels(EntityPlayerMPFake p) {
        var fuels = new HashMap<String, Integer>();
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            var plain = MenuActions.read(stack);
            if (stack.isEmpty() || plain.id().startsWith("reserved:")) continue;
            if (List.of("coal", "charcoal").contains(plain.id()) || stack.is(ItemTags.PLANKS) && stack.has(DataComponents.COOKING_FUEL))
                fuels.merge(plain.id(), plain.count(), Integer::sum);
        }
        return fuels;
    }
}
