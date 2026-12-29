package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;

/** Disposable arrival snapshot. Only 12 of the 16 balls were logged on the last spruce trip.
 * Stage the observed balance, never a field receipt. Let the actual workers select their first jobs. */
public final class YardCargoProbe implements SiteLab {
    private static final boolean SOURCE = "claySource".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean RETRY = "retryOwner".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean FINISH = SOURCE || RETRY || "finishedBatch".equals(System.getProperty("olympus.test.labCase"));
    private static final boolean TWO = FINISH || "twoOvens".equals(System.getProperty("olympus.test.labCase"));
    private static final int FINISH_BY = (SOURCE ? 32 : 16) * SmeltPlan.COOK_TICKS + 2000;
    private static final BlockPos SITE = new BlockPos(104, SiteStage.FLOOR, 100);
    private static final BlockPos OVEN = SITE.offset(9, 0, -4);
    private static final BlockPos SECOND = OVEN.west(2);
    // Tables are searched within two cells per axis. Both starts face a clear diagonal north of the ovens.
    private static final BlockPos BENCH = OVEN.north(3);
    private static final Map<String, Integer> BILL = Map.of("spruce_log", 98, "spruce_stairs", 52,
            "spruce_fence", 17, "spruce_trapdoor", 14, "spruce_slab", 3, "spruce_planks", 1,
            "spruce_door", 1, "glass_pane", 4, "bricks", 2, "brick_wall", 1);
    private static final Map<String, Integer> PACK = Map.of("sand", 6, "clay_ball", 16, "coal", 13);
    private final List<Agent> crew = Roster.SLOTS.stream().limit(4).map(s -> new Agent(s, s)).toList();
    private final Skill[] workers = new Skill[4];
    private final RetryOwner retry = RETRY ? new RetryOwner() : null;
    private final ClaySource source = SOURCE ? new ClaySource() : null;
    private final int[] departures = new int[4];
    private Tasks tasks;
    private SchematicBuild build;
    private int joined, settle, age, handoff, charged;
    private int glassPaid, brickPaid;
    private List<Batch> batches;
    private int crafted, delivered, unattended, unloaded;

    @Override public int limit() { return FINISH ? FINISH_BY + 1200 : 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn " + crew.getFirst().alias());
            return false;
        }
        if (joined < crew.size()) {
            var agent = crew.get(joined);
            if (!SiteStage.here(server, List.of(agent))) return false;
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
            if (++joined < crew.size()) command.accept("spawn " + crew.get(joined).alias());
            return false;
        }
        if (settle++ == 0) {
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                SiteStage.put(p, start(i));
                SiteStage.kit(p, i == 0 ? PACK : Map.of());
            }
            return false;
        }
        if (settle < 24) return false;
        if (build == null) {
            begin(server);
            return false;
        }
        return observe(server);
    }

    private BlockPos start(int i) {
        // Two builders at the furnace, two still walking in. Either nearby worker can be sent for spruce.
        return i < 2 ? SITE.offset(8 + 2 * i, 0, -6) : SITE.offset(4 * i, 0, 128);
    }

    private void begin(MinecraftServer server) {
        if (FINISH) {
            // Accelerate wall time only. The two menu loads still have to cook for 200 real ticks per item.
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            // A fixed empty work surface for the 3x2 pane recipe. No boards or ingredients in the kit.
            server.overworld().setBlockAndUpdate(BENCH, Blocks.CRAFTING_TABLE.defaultBlockState());
        }
        // Simple supported rows with the outstanding spruce and masonry bill, not the original terrain.
        var cells = new LinkedHashMap<BlockPos, String>();
        for (int i = 0; i < 98; i++) cells.put(new BlockPos(i % 14, 0, i / 14), "minecraft:spruce_log[axis=y]");
        for (int i = 0; i < 52; i++) cells.put(new BlockPos(i % 13, 0, 8 + 2 * (i / 13)), "minecraft:spruce_stairs");
        for (int i = 0; i < 17; i++) cells.put(new BlockPos(i, 0, 16), "minecraft:spruce_fence");
        for (int i = 0; i < 14; i++) cells.put(new BlockPos(i, 0, 18), "minecraft:spruce_trapdoor");
        for (int i = 0; i < 3; i++) cells.put(new BlockPos(16 + i, 0, 0), "minecraft:spruce_slab");
        cells.put(new BlockPos(20, 0, 0), "minecraft:spruce_planks");
        cells.put(new BlockPos(20, 0, 2), "minecraft:spruce_door[half=lower]");
        cells.put(new BlockPos(20, 1, 2), "minecraft:spruce_door[half=upper]");
        for (int i = 0; i < 4; i++) cells.put(new BlockPos(16 + i, 0, 2), "minecraft:glass_pane");
        for (int i = 0; i < 2; i++) cells.put(new BlockPos(16 + i, 0, 4), "minecraft:bricks");
        cells.put(new BlockPos(19, 0, 4), "minecraft:brick_wall");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("YardCargo", 24, 16, 24, cells));
        build = new SchematicBuild(plan, SITE, crew, tasks, new SchematicArchive(Path.of("yard-cargo.json")),
                SchematicRecipes.capture(server), null);
        SiteStage.looked(build, "spruce_log");
        check(build.due().equals(BILL) && plan.report.unsupported() == 0 && plan.report.impossible() == 0,
                "Unexpected yard bill " + build.due() + " " + plan.report);
        var claims = tasks.claims();
        claims.reserveYard(build, build.area());
        var carrier = player(server, crew.getFirst());
        if (SOURCE) source.stage(server, carrier);
        int now = server.getTickCount();
        check(claims.loads.install(SiteKiln.cell(SITE), carrier.getUUID(), 1, now), "No furnace permit");
        server.overworld().setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState());
        claims.kilns.placed(carrier, OVEN);
        check(claims.loads.free(SiteKiln.cell(SITE), SiteKiln.cell(start(0)), now) != null
                && oven(server).isEmpty(), "Missing free site furnace");
        if (TWO) {
            var site = SiteKiln.cell(SITE);
            int limit = SmeltPlan.kilns(SmeltPlan.pieces(build.due()), crew.size());
            check(claims.loads.install(site, carrier.getUUID(), limit, now), "Second furnace refused, limit=" + limit);
            server.overworld().setBlockAndUpdate(SECOND, Blocks.FURNACE.defaultBlockState());
            claims.kilns.placed(carrier, SECOND);
            check(claims.loads.count(site, now) == 2, "Missing second permit receipt");
            for (var at : List.of(OVEN, SECOND)) {
                var cell = SiteKiln.cell(at);
                check(FieldKilns.crews(server.overworld(), at) && furnace(server, at).isEmpty()
                        && claims.loads.free(site, cell, now) == claims.loads.at(cell)
                        && claims.availableStation(carrier, at), "Unavailable crew furnace " + at);
            }
            Olympus.LOG.info("YARD_CARGO twoOvens={} limit={}", List.of(OVEN, SECOND), limit);
        }
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            var p = player(server, agent);
            check(Survival.allowed(agent, p) && p.onGround() && p.blockPosition().equals(start(i))
                    && SchematicSupply.held(p).equals(i == 0 ? PACK : Map.of()), "Wrong start " + agent.alias());
            if (i < 2) {
                requireStation(p, OVEN);
                if (TWO) requireStation(p, SECOND);
                if (FINISH) {
                    requireStation(p, BENCH);
                    if (i == 0) Workshop.learn(p.level(), BENCH, false);
                    check(Workshop.known(claims, p, false, false).anyMatch(BENCH::equals),
                            "Unregistered bench " + BENCH.toShortString() + " for " + agent.alias());
                }
            }
            workers[i] = build.member(agent);
            tasks.start(agent, p, UUID.randomUUID(), workers[i], build::finished);
        }
        Olympus.LOG.info("YARD_CARGO staged={} carrier={} site={} oven={} bill={}", PACK, crew.getFirst().alias(), SITE, OVEN, BILL);
    }

    private void requireStation(EntityPlayerMPFake p, BlockPos at) {
        var type = at.equals(BENCH) ? Blocks.CRAFTING_TABLE : Blocks.FURNACE;
        if (at.equals(Workshop.withinReach(p, type, at::equals))) return;
        var center = Vec3.atCenterOf(at);
        var hit = Sight.ray(p, center);
        throw new AssertionError("Station " + type + " at=" + at.toShortString() + " from=" + p.blockPosition().toShortString()
                + " delta=" + at.subtract(p.blockPosition()).toShortString() + " eyeDistance=" + p.getEyePosition().distanceTo(center)
                + " hit=" + (hit == null ? "none" : hit.getType() + "@" + hit.getBlockPos().toShortString())
                + " reach=" + p.isWithinBlockInteractionRange(at, 0) + " permitted=" + Protection.permits(p, at));
    }

    private static FurnaceBlockEntity oven(MinecraftServer server) {
        return furnace(server, OVEN);
    }

    private static FurnaceBlockEntity furnace(MinecraftServer server, BlockPos at) {
        return (FurnaceBlockEntity) server.overworld().getBlockEntity(at);
    }

    private record Balance(int carrier, int peers, int transit, int kiln) {
        int total() { return carrier + peers + transit + kiln; }
    }

    private Balance count(MinecraftServer server, Item item, int slot) {
        int peers = 0, transit = 0;
        for (var agent : crew) {
            var p = player(server, agent);
            if (!agent.equals(crew.getFirst())) {
                int held = p.getInventory().countItem(item);
                if (held > 0) check(p.getStats().getValue(Stats.ITEM_PICKED_UP, item) >= held, "Missing handoff receipt");
                peers += held;
            }
            var cursor = p.containerMenu.getCarried();
            if (cursor.is(item)) transit += cursor.getCount();
        }
        for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(OVEN).inflate(12)))
            if (drop.getItem().is(item)) transit += drop.getItem().getCount();
        var stack = oven(server).getItem(slot);
        int stored = stack.is(item) ? stack.getCount() : 0;
        if (TWO) {
            var other = furnace(server, SECOND).getItem(slot);
            if (other.is(item)) stored += other.getCount();
        }
        return new Balance(player(server, crew.getFirst()).getInventory().countItem(item), peers, transit, stored);
    }

    private boolean observe(MinecraftServer server) {
        age++;
        boolean leftLoaded = false;
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            check(p != null && Survival.allowed(crew.get(i), p) && (batches != null || tasks.assigned(crew.get(i), workers[i])),
                    "Lost worker " + i + " at tick " + age);
            if (departures[i] == 0 && dispatched(workers[i])) {
                departures[i] = age;
                Olympus.LOG.info("YARD_CARGO dispatch={} tick={} pack={}", crew.get(i).alias(), age, SchematicSupply.held(p));
                if (TWO && batches == null) {
                    var pack = SchematicSupply.held(p);
                    if (i == 1) check(pack.isEmpty(), "Peer left with cargo " + pack);
                    leftLoaded |= pack.containsKey("sand") || pack.containsKey("clay_ball");
                }
            }
        }
        if (batches != null) return finish(server);
        var sand = count(server, Items.SAND, 0);
        var clay = count(server, Items.CLAY_BALL, 0);
        var coal = count(server, Items.COAL, 1);
        if (TWO) return both(server, sand, clay, coal, leftLoaded);
        boolean lit = server.overworld().getBlockState(OVEN).getValue(BlockStateProperties.LIT);
        // Finish before even one smelt can complete. A burning furnace can have spent exactly one coal.
        check(oven(server).getItem(2).isEmpty() && sand.total() == 6 && clay.total() == 16
                && coal.total() + (lit ? 1 : 0) == 13, "Unbalanced cargo " + sand + " " + clay + " " + coal + " lit=" + lit);
        check(build.verified() == 0 && build.stats().paid() == 0 && build.due().equals(BILL), "Unexpected construction credit");
        if (handoff == 0 && sand.peers() + clay.peers() > 0) handoff = age;
        if (charged == 0 && sand.kiln() + clay.kiln() > 0 && (lit || coal.kiln() > 0)) charged = age;
        if (departures[0] == 0 && age < SmeltPlan.COOK_TICKS - 1) return false;
        Olympus.LOG.info("YARD_CARGO tick={} departures={} handoff={} charged={} sand={} clay={} coal={} lit={} actions={}",
                age, java.util.Arrays.toString(departures), handoff, charged, sand, clay, coal, lit, build.actions());
        check(handoff > 0 || charged > 0, departures[0] > 0 ? "Carrier redispatched before any kiln input or handoff"
                : "No departure or paid use during the observation window");
        return true;
    }

    /** Before any output, one lit furnace has consumed exactly one coal. Accept either loading order. */
    private boolean both(MinecraftServer server, Balance sand, Balance clay, Balance coal, boolean leftLoaded) {
        var claims = tasks.claims();
        int fires = 0;
        boolean released = true;
        for (var at : List.of(OVEN, SECOND)) {
            var oven = furnace(server, at);
            var cell = SiteKiln.cell(at);
            var record = claims.loads.at(cell);
            boolean visiting = claims.loads.visited(cell);
            boolean busy = claims.inUse(player(server, crew.getFirst()), at);
            long menus = crew.stream().map(agent -> player(server, agent)).filter(p ->
                    p.containerMenu instanceof FurnaceMenu menu && menu.getSlot(0).container == oven).count();
            check(record != null && SiteKiln.cell(SITE).equals(claims.loads.site(cell)) && FieldKilns.crews(server.overworld(), at)
                    && menus <= 1 && (menus == 0 || busy) && (!busy || visiting), "Conflicting furnace claim " + at);
            released &= !visiting && !busy;
            var input = oven.getItem(0);
            var fuel = oven.getItem(1);
            boolean lit = server.overworld().getBlockState(at).getValue(BlockStateProperties.LIT);
            if (lit) fires++;
            check(oven.getItem(2).isEmpty() && (fuel.isEmpty() || fuel.is(Items.COAL))
                    && record.total() == input.getCount(), "Unexpected furnace balance " + at);
            if (!input.isEmpty()) {
                boolean glass = input.is(Items.SAND);
                check((glass || input.is(Items.CLAY_BALL)) && (glass ? "glass" : "brick").equals(record.product()),
                        "Missing product receipt " + at);
                int paid = fuel.getCount() + (lit ? 1 : 0);
                if (paid == 0) continue;
                check(input.getCount() == (glass ? 6 : 16) && paid == (glass ? 1 : 2), "Wrong paid batch " + at);
                if (glass && glassPaid == 0) glassPaid = age;
                if (!glass && brickPaid == 0) brickPaid = age;
            }
        }
        check(sand.total() == 6 && clay.total() == 16 && coal.total() + fires == 13,
                "Unbalanced cargo " + sand + " " + clay + " " + coal + " fires=" + fires);
        check(build.verified() == 0 && build.stats().paid() == 0 && build.due().equals(BILL), "Unexpected construction credit");
        boolean loaded = glassPaid > 0 && brickPaid > 0 && sand.kiln() == 6 && clay.kiln() == 16
                && fires == 2 && released && departures[1] > 0;
        if (!leftLoaded && !loaded && age < SmeltPlan.COOK_TICKS - 1) return false;
        Olympus.LOG.info("YARD_CARGO twoOvens tick={} departures={} glassPaid={} brickPaid={} sand={} clay={} coal={} fires={} released={} actions={}",
                age, java.util.Arrays.toString(departures), glassPaid, brickPaid, sand, clay, coal, fires, released, build.actions());
        check(!leftLoaded, "Spruce scout left with payable raw cargo");
        check(loaded, "Missing empty peer departure or two paid, burning, released loads");
        if (FINISH) {
            batches = List.of(new Batch(server, OVEN), new Batch(server, SECOND));
            if (RETRY || SOURCE) {
                // The bench makes six walls at a time. Neither case includes a stonecutter.
                int blocks = SmeltPlan.product("bricks").pieces(BILL.get("bricks"));
                int walls = SmeltPlan.product("brick_wall").pieces(BILL.get("brick_wall"));
                int paid = claims.loads.holding(SiteKiln.cell(SITE), "brick");
                int due = blocks + walls - paid;
                Olympus.LOG.info("YARD_RETRY blocks={} walls={} paid={} stillDue={}", blocks, walls, paid, due);
                check(blocks == 8 && walls == 24 && paid == clay.kiln() && due == 16, "Wrong clay debt");
            }
            return false;
        }
        return true;
    }

    /** Follow one known furnace from ignition to the exact menu transfer. Never count estimated progress. */
    private final class Batch {
        final BlockPos at;
        final Item raw, output;
        final int size;
        int ready, taken, cooked, fuel, spent = 1, collector = -1, before, early;
        boolean lit;

        Batch(MinecraftServer server, BlockPos at) {
            this.at = at;
            var oven = furnace(server, at);
            raw = oven.getItem(0).getItem();
            output = raw == Items.SAND ? Items.GLASS : Items.BRICK;
            size = oven.getItem(0).getCount();
            fuel = oven.getItem(1).getCount();
        }

        void observe(MinecraftServer server, Map<Item, Integer> stock) {
            if (taken != 0) return;
            var oven = furnace(server, at);
            var kiln = tasks.claims().loads.at(SiteKiln.cell(at));
            check(oven != null && kiln != null && FieldKilns.crews(server.overworld(), at), "Lost batch at " + at);
            var in = oven.getItem(0);
            var fire = oven.getItem(1);
            var out = oven.getItem(2);
            check((in.isEmpty() || in.is(raw)) && (fire.isEmpty() || fire.is(Items.COAL))
                    && (out.isEmpty() || out.is(output)), "Changed ingredients at " + at);
            // The second coal can enter the fire only after the first eight items.
            if (fuel != fire.getCount()) {
                check(fuel == 1 && fire.isEmpty() && early + out.getCount() >= 8
                        && server.overworld().getBlockState(at).getValue(BlockStateProperties.LIT), "Unpaid burn at " + at);
                fuel = 0;
                spent++;
            }
            // A wall that waits for the first pieces has them fetched while the rest burns on. That needs the same receipt as a whole load.
            int fetched = size - early - in.getCount() - out.getCount();
            if (ready == 0 && fetched > 0 && !in.isEmpty()) {
                check(collector >= 0, "No early pickup receipt at " + at);
                var agent = crew.get(collector);
                check(tasks.assigned(agent, workers[collector]) && fetched <= cooked + 1
                                && player(server, agent).getInventory().countItem(output) == before + fetched,
                        "Unconfirmed early transfer at " + at);
                early += fetched;
                cooked = 0;
                Olympus.LOG.info("YARD_BATCH early={} item={} count={} tick={} at={}", agent.alias(), output, fetched, age, at);
            }
            if (ready > 0 && out.isEmpty()) {
                check(collector >= 0 && in.isEmpty() && kiln.total() == 0, "No furnace pickup receipt at " + at);
                var agent = crew.get(collector);
                var p = player(server, agent);
                check(tasks.assigned(agent, workers[collector]) && p.getInventory().countItem(output) == before + size - early,
                        "Unconfirmed output transfer at " + at);
                taken = age;
                Olympus.LOG.info("YARD_BATCH pickup={} item={} count={} tick={} at={}", agent.alias(), output, size, age, p.blockPosition());
                return;
            }
            check(in.getCount() + out.getCount() == size - early && kiln.total() == size - early && out.getCount() >= cooked,
                    "Changed batch at " + at + " after " + age);
            cooked = out.getCount();
            if (ready == 0 && cooked == size - early) {
                ready = age;
                Olympus.LOG.info("YARD_BATCH ready={} count={} tick={} at={}", output, cooked, age, at);
            }
            for (var stack : List.of(in, fire, out)) add(stock, stack);
            collector = -1;
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                if (p.containerMenu instanceof FurnaceMenu menu && menu.getSlot(0).container == oven) {
                    check(collector < 0 && tasks.claims().inUse(p, at) && tasks.claims().loads.visited(kiln.at),
                            "Conflicting pickup at " + at);
                    collector = i;
                    before = p.getInventory().countItem(output);
                }
            }
        }

        @Override public String toString() { return output + "=" + (early + cooked) + "/" + size + " ready=" + ready + " taken=" + taken; }
    }

    private static void add(Map<Item, Integer> stock, ItemStack stack) {
        if (!stack.isEmpty()) stock.merge(stack.getItem(), stack.getCount(), Integer::sum);
    }

    private boolean finish(MinecraftServer server) {
        if (RETRY) retry.observe(server);
        if (SOURCE) source.observe(server);
        var level = server.overworld();
        int local = 0, assigned = 0;
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            var p = player(server, agent);
            if (p.level() == level && build.away(p.blockPosition()) <= CrewStock.YARD) local++;
            if (tasks.assigned(agent, workers[i])) assigned++;
        }
        boolean loaded = level.isLoaded(OVEN) && level.isLoaded(SECOND);
        if (!loaded) unloaded++;
        if (local == 0) unattended++;
        if (age % 400 == 0 || local == 0 && unattended == 1 || !loaded && unloaded == 1 || age >= FINISH_BY)
            Olympus.LOG.info("YARD_BATCH tick={} local={} assigned={} unattendedTicks={} unloadedTicks={} loads={} departures={} crafted={} delivered={} actions={}",
                    age, local, assigned, unattended, unloaded, batches, java.util.Arrays.toString(departures), crafted, delivered, build.actions());
        if (SOURCE && age >= FINISH_BY) source.requireReturn();
        check(age < FINISH_BY, "Unfinished loads " + batches + " crafted=" + crafted + " delivered=" + delivered + " " + build.actions());
        // The observer must not keep an abandoned yard loaded.
        if (!loaded) return false;

        var stock = new LinkedHashMap<Item, Integer>();
        int spent = 0, panes = 0, blocks = 0, walls = 0;
        for (var batch : batches) {
            batch.observe(server, stock);
            if (SOURCE && batch.taken > 0) source.reuse(server, batch, stock);
            spent += batch.spent;
        }
        for (var agent : crew) {
            var p = player(server, agent);
            for (var stack : p.getInventory()) add(stock, stack);
            for (var slot : p.containerMenu.slots) if (slot.container instanceof CraftingContainer) add(stock, slot.getItem());
            add(stock, p.containerMenu.getCarried());
            panes += p.getStats().getValue(Stats.ITEM_CRAFTED, Items.GLASS_PANE);
            blocks += p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BRICKS);
            if (SOURCE) walls += p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BRICK_WALL);
            if (delivered == 0 && p.level() == level && build.area().contains(p.position())
                    && (p.getInventory().countItem(Items.GLASS_PANE) > 0 || p.getInventory().countItem(Items.BRICKS) > 0)) {
                delivered = age;
                Olympus.LOG.info("YARD_BATCH delivered={} tick={} at={} pack={}", agent.alias(), age, p.blockPosition(), SchematicSupply.held(p));
            }
        }
        var bounds = build.area().inflate(16);
        if (SOURCE) for (var bank : ClaySource.BANKS) bounds = bounds.minmax(new AABB(bank).inflate(8));
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, bounds)) add(stock, drop.getItem());
        // Only actual drawing positions can account for a paid item no longer in a pack.
        int windows = 0, wall = 0;
        for (int i = 0; i < 4; i++) if (level.getBlockState(SITE.offset(16 + i, 0, 2)).is(Blocks.GLASS_PANE)) windows++;
        for (int i = 0; i < 2; i++) if (level.getBlockState(SITE.offset(16 + i, 0, 4)).is(Blocks.BRICKS)) wall++;
        int placedWall = SOURCE && level.getBlockState(SITE.offset(19, 0, 4)).is(Blocks.BRICK_WALL) ? 1 : 0;
        int clay = 16 + (SOURCE ? 4 * source.mined : 0);
        int coal = spent + (SOURCE ? source.burned : 0);
        check(stock.getOrDefault(Items.COAL, 0) + coal == 13 && (panes == 0 || panes == 16)
                && stock.getOrDefault(Items.GLASS_PANE, 0) + windows == panes && stock.getOrDefault(Items.BRICKS, 0) + wall + walls == blocks
                && (!SOURCE || (walls == 0 || walls == 6) && stock.getOrDefault(Items.BRICK_WALL, 0) + placedWall == walls)
                && stock.getOrDefault(Items.SAND, 0) + stock.getOrDefault(Items.GLASS, 0) + 6 * (panes / 16) == 6
                && stock.getOrDefault(Items.CLAY_BALL, 0) + stock.getOrDefault(Items.BRICK, 0) + 4 * blocks == clay,
                "Unbalanced tick=" + age + " stock=" + stock + " spent=" + coal + " panes=" + panes + " blocks=" + blocks + " clay=" + clay
                        + (SOURCE ? " picked=" + source.picked + " returned=" + source.returned : ""));
        int placed = windows + wall + placedWall;
        check(build.verified() <= placed && build.stats().paid() <= placed
                && (!SOURCE || 1 - build.due().getOrDefault("brick_wall", 0) <= placedWall)
                && 4 - build.due().getOrDefault("glass_pane", 0) <= windows && 2 - build.due().getOrDefault("bricks", 0) <= wall,
                "Premature credit at tick " + age + " " + build.due());
        if (crafted == 0 && panes + blocks > 0) {
            crafted = age;
            Olympus.LOG.info("YARD_BATCH craft={} panes={} bricks={} stock={}", crafted, panes, blocks, stock);
        }
        if (SOURCE) source.progress(server, stock, windows, blocks, wall, walls, placedWall);
        if (crafted == 0 || delivered == 0 || batches.stream().anyMatch(batch -> batch.taken == 0)) return false;
        if ((RETRY || SOURCE) && (windows != 4 || build.due().getOrDefault("glass_pane", 0) != 0
                || build.stats().paid() < 4 || build.verified() < 4)) return false;
        if (RETRY && !retry.complete()) return false;
        if (SOURCE) {
            if (build.verified() < 7 && age < FINISH_BY - 1) return false;
            source.requireReturn();
            check(source.reloaded > 0 && source.handed == 2 && source.burned == 2 && coal == 5,
                    "Missing paid follow-up fire, reload=" + source.reloaded + " coal received=" + source.handed
                            + " extra burned=" + source.burned);
            check(blocks == 8 && wall == 2 && walls == 6 && placedWall == 1 && build.stats().paid() == 7
                            && build.verified() == 7 && build.due().getOrDefault("brick_wall", 0) == 0
                            && build.due().getOrDefault("bricks", 0) == 0,
                    "Incomplete masonry, blocks=" + wall + "/" + blocks + " walls=" + placedWall + "/" + walls
                            + " verified=" + build.verified());
        }
        check(spent == 3, "Unexpected fuel cost " + spent);
        Olympus.LOG.info("YARD_BATCH complete={} loads={} spent={} crafted={} delivered={} panes={} bricks={} stock={} placed={} verified={}",
                age, batches, coal, crafted, delivered, panes, blocks, stock, placed, build.verified());
        return true;
    }

    /** Both approaches have a dry bank 39–40 blocks outside the footprint. No report or route is supplied. */
    private final class ClaySource {
        private static final List<BlockPos> BANKS = List.of(SITE.offset(13, 0, -40), SITE.offset(6, 0, 62));
        private final List<BlockPos> deposit = BANKS.stream().flatMap(b -> java.util.stream.Stream.of(
                b, b.east(), b.south(), b.east().south())).toList();
        private final int[] receipts = new int[workers.length], carrying = new int[workers.length];
        private final MaterialTrip[] lastSearch = new MaterialTrip[workers.length];
        private int searches, sighted, mined, picked, returned, handed, burned, reloaded, craftedPieces, credited;

        void stage(MinecraftServer server, EntityPlayerMPFake carrier) {
            var level = server.overworld();
            var claims = tasks.claims();
            for (var at : deposit) {
                check(Protection.permits(carrier, at) && !claims.nearSettlement(at) && !claims.inYard(at)
                        && !claims.building(at) && !claims.building(at.above()) && level.getBlockState(at).isAir()
                        && level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK), "Invalid clay bank " + at);
                check(level.setBlockAndUpdate(at, Blocks.CLAY.defaultBlockState()), "Cannot stage bank " + at);
            }
            Olympus.LOG.info("YARD_CLAY banks={} blocks={}", BANKS, deposit.size());
        }

        void observe(MinecraftServer server) {
            int cuts = 0, coal = 0;
            for (int i = 0; i < workers.length; i++) {
                var agent = crew.get(i);
                var p = player(server, agent);
                var feet = p.blockPosition();
                var child = read(workers[i], "child");
                if (child instanceof SiteErrand e) child = read(e, "child");
                if (child instanceof MaterialTrip trip && read(trip, "child") instanceof MaterialTrip side) child = side;
                if (child instanceof MaterialTrip trip && trip.item().equals("clay_ball")) {
                    if (trip != lastSearch[i]) {
                        lastSearch[i] = trip;
                        searches++;
                        Olympus.LOG.info("YARD_CLAY search={} tick={} heading={} from={}", agent.alias(), age, trip.heading(), feet);
                    }
                    if (sighted == 0 && read(trip, "target") instanceof OutcropSight.Find find && deposit.contains(find.pos())) {
                        sighted = age;
                        Olympus.LOG.info("YARD_CLAY sighted={} tick={} target={} from={}", agent.alias(), age, find.pos(), feet);
                    }
                }
                cuts += p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY);
                // Only the original carrier starts with coal. Count actual pickups by other workers.
                if (i != 0) coal += p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COAL);
                int count = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL);
                int held = p.getInventory().countItem(Items.CLAY_BALL);
                if (count > receipts[i]) {
                    int got = count - receipts[i];
                    receipts[i] = count;
                    boolean atBank = BANKS.stream().anyMatch(bank -> feet.closerThan(bank, 8));
                    Olympus.LOG.info("YARD_CLAY pickup={} tick={} got={} atBank={} held={} at={}", agent.alias(), age, got, atBank, held, feet);
                    if (atBank) {
                        picked += got;
                        carrying[i] += got;
                        check(held >= carrying[i], "Missing mined clay in pack");
                    }
                }
                if (carrying[i] > 0 && build.away(feet) <= 6 && Math.abs(feet.getY() - SITE.getY()) <= 1
                        && p.onGround() && held >= carrying[i]) {
                    returned += carrying[i];
                    Olympus.LOG.info("YARD_CLAY returned={} tick={} paid={} total={} at={}", agent.alias(), age, carrying[i], returned, feet);
                    carrying[i] = 0;
                }
            }
            if (coal != handed) {
                handed = coal;
                Olympus.LOG.info("YARD_CLAY coalReceived={} tick={}", handed, age);
            }
            if (cuts != mined) {
                long opened = deposit.stream().filter(at -> server.overworld().isLoaded(at) && server.overworld().getBlockState(at).isAir()).count();
                check(cuts == opened && cuts > mined, "Mining receipts disagree with bank " + cuts + "/" + opened);
                mined = cuts;
                Olympus.LOG.info("YARD_CLAY mined={} tick={}", mined, age);
            }
        }

        // Once the original pickup is confirmed, the same oven can receive the newly returned clay.
        void reuse(MinecraftServer server, Batch batch, Map<Item, Integer> stock) {
            var oven = furnace(server, batch.at);
            var in = oven.getItem(0);
            var fuel = oven.getItem(1);
            var out = oven.getItem(2);
            boolean lit = server.overworld().getBlockState(batch.at).getValue(BlockStateProperties.LIT);
            check((in.isEmpty() || in.is(Items.CLAY_BALL)) && (fuel.isEmpty() || fuel.is(Items.COAL))
                    && (out.isEmpty() || out.is(Items.BRICK)), "Unexpected second batch at " + batch.at);
            if (age > batch.taken && lit && (!batch.lit || fuel.getCount() < batch.fuel)) burned++;
            batch.lit = lit;
            batch.fuel = fuel.getCount();
            if (!in.isEmpty() || !out.isEmpty()) {
                var load = tasks.claims().loads.at(SiteKiln.cell(batch.at));
                check(load != null && "brick".equals(load.product()) && load.total() == in.getCount() + out.getCount(),
                        "Unrecorded follow-up charge " + batch.at);
                if (reloaded == 0) reloaded = age;
            }
            for (var stack : List.of(in, fuel, out)) add(stock, stack);
        }

        void progress(MinecraftServer server, Map<Item, Integer> stock, int windows, int blocks, int placed, int walls, int segments) {
            if (placed == 2 && blocks == 2 && walls == 0 && stock.getOrDefault(Items.BRICK, 0) == 24)
                observeWall(server);
            if (age % 800 != 0 && age != FINISH_BY - 1 && age != reloaded
                    && craftedPieces == blocks + walls && credited == build.verified()) return;
            craftedPieces = blocks + walls;
            credited = build.verified();
            var packs = new LinkedHashMap<String, String>();
            for (var agent : crew) {
                var p = player(server, agent);
                packs.put(agent.alias(), build.away(p.blockPosition()) + " away " + SchematicSupply.held(p));
            }
            Olympus.LOG.info("YARD_CLAY tick={} searches={} sighted={} mined={} picked={} returned={} reloaded={} extraCoal={} fired={} inKilns={} blocks={}/{} walls={}/{} windows={} verified={} packs={}",
                    age, searches, sighted, mined, picked, returned, reloaded, burned, stock.getOrDefault(Items.BRICK, 0) + 4 * blocks,
                    tasks.claims().loads.holding(SiteKiln.cell(SITE), "brick"), placed, blocks, segments, walls, windows, build.verified(), packs);
        }

        private final int[] lastEmpty = new int[workers.length], emptyTurns = new int[workers.length];

        /** Only the no-load, no-store fallthrough sets nextErrand to this turn + 40.
         * Sample the first and twelfth fallthrough, plus the observed stall at 4800 and the deadline. */
        private void observeWall(MinecraftServer server) {
            boolean sample = age == 4800 || age == FINISH_BY - 1;
            for (int i = 0; i < workers.length; i++) {
                var m = workers[i];
                int turn = (int) read(m, "lastTurn");
                if ((int) read(m, "nextErrand") != turn + 40 || lastEmpty[i] == turn) continue;
                lastEmpty[i] = turn;
                int n = ++emptyTurns[i];
                sample |= n == 1 || n == 12;
            }
            if (sample) wallSnapshot(server);
        }

        private int timer(Object owner, String field, String key) {
            var value = ((Map<?, ?>) read(owner, field)).get(key);
            return value == null ? 0 : (int) value;
        }

        /** Use only the crew's read-only cover and hands queries. Never run supply(), wallCutter(), ask() or a turn. */
        private Object inspect(Skill m, String method, String item) {
            try {
                var query = m.getClass().getDeclaredMethod(method, String.class);
                query.setAccessible(true);
                return query.invoke(m, item);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        }

        @SuppressWarnings("unchecked")
        private void wallSnapshot(MinecraftServer server) {
            int now = server.getTickCount();
            var all = new LinkedHashMap<String, Map<String, Integer>>();
            var idle = new LinkedHashMap<String, Map<String, Integer>>();
            var stock = new LinkedHashMap<String, Integer>();
            var out = new LinkedHashMap<String, Integer>();
            var due = build.due();
            for (int i = 0; i < workers.length; i++) {
                var agent = crew.get(i);
                var p = player(server, agent);
                var m = workers[i];
                var pack = SchematicSupply.held(p);
                if (dispatched(m)) out.merge("spruce_log", 1, Integer::sum);
                if (!pack.containsKey("brick")) continue;
                all.put(agent.alias(), pack);
                pack.forEach((id, n) -> stock.merge(id, n, Integer::sum));
                int turn = (int) read(m, "lastTurn");
                var blocked = new java.util.ArrayList<String>();
                for (String key : List.of("ended", "called", "lent", "fetching"))
                    if ((boolean) read(m, key)) blocked.add(key);
                for (String key : List.of("job", "child", "pillarTop", "asked", "kilnCargo", "yardFuel"))
                    if (read(m, key) != null) blocked.add(key);
                if (read(m, "trapped") != null && (int) read(m, "climbFailures") > 0) blocked.add("stuck");
                if (read(m, "body") != p || !p.isAlive() || p.level() != server.overworld() || !p.onGround()) blocked.add("body");
                if (now - turn > 20 || build.away(p.blockPosition()) > CrewStock.YARD) blocked.add("away");
                if (((java.util.Set<?>) read(build, "relieved")).contains(agent.alias()) || !tasks.assigned(agent, m)) blocked.add("off");
                if (blocked.isEmpty()) idle.put(agent.alias(), pack);
                var gates = new LinkedHashMap<String, Integer>();
                for (String id : List.of("bricks", "brick_wall")) {
                    gates.put(id + ".shun", timer(m, "shunned", id));
                    gates.put(id + ".bench", timer(build, "benchless", id));
                    gates.put(id + ".retry", timer(build, "supplyRetry", id));
                }
                gates.values().removeIf(t -> t <= turn);
                var hand = ((List<CrewStock.Hand<Skill>>) inspect(m, "hands", "brick")).stream()
                        .filter(h -> h.held() > 0).findFirst().orElse(null);
                String peer = "none";
                if (hand != null) {
                    var donor = hand.who();
                    var other = (EntityPlayerMPFake) read(donor, "body");
                    int heldFor = read(donor, "sourcing") == null ? turn - (int) read(donor, "gained") : hand.idle();
                    var offer = new CrewStock.Hand<>(donor, hand.able(), hand.away(), hand.quiet(), hand.out(),
                            hand.held(), heldFor, hand.promise(), hand.promised(), hand.since());
                    int need = 24 - pack.get("brick");
                    peer = "%s x%d able=%s away=%.1f quiet=%d out=%s heldFor=%d donor=%s closed=%d crowded=%s".formatted(
                            other.getScoreboardName(), hand.held(), hand.able(), hand.away(), hand.quiet(), hand.out(), heldFor,
                            CrewStock.donor(List.of(offer), need, CrewStock.YARD) != null,
                            timer(m, "closed", CrewGift.pair(other, "brick")), CrewGift.crowded(p, other, p.getX(), p.getY(), p.getZ()));
                }
                Olympus.LOG.info("YARD_HAND tick={} name={} turn={} empty40={} lastEmpty={} nextErrand={} waitTurn={} idle={} settle={} blocked={} freeSlot={} permit={} nextAsk={} cover={} gates={} gift={} peer={}",
                        age, agent.alias(), turn, emptyTurns[i], lastEmpty[i], read(m, "nextErrand"), read(m, "waitTurn"),
                        read(m, "idle"), read(m, "settle"), blocked, p.getInventory().getFreeSlot(), Protection.permits(p, p.blockPosition()),
                        read(m, "nextAsk"), inspect(m, "cover", "brick_wall"), gates,
                        read(m, "taking") instanceof CrewGift gift && gift.open() ? gift.item() : "-", peer);
            }
            // Separate pure projection for the observed two full packs and empty ovens. Never book a load.
            var routes = tasks.routes((List<SchematicMaterials.Recipe>) read(build, "recipes"));
            var packs = new SupplyPlan.Stock(stock, stock, Map.of(), Map.of(), Map.of(), 0, out, 0);
            var plan = new SupplyPlan(Map.of(), due, due, packs, crew.size(), routes, "spruce_log");
            var quote = plan.next(stock, l -> l.work() == SupplyPlan.Work.CRAFT && l.item().equals("bricks"));
            Olympus.LOG.info("YARD_WALL tick={} due={} packs={} idle={} out={} projectedGrid={} split={} eligibleSplit={} scanned={} cleanup={} plannedAt={} plans={}",
                    age, due, all, idle.keySet(), out, quote, SchematicBuild.BrickBatch.split(all, due, plan),
                    SchematicBuild.BrickBatch.split(idle, due, plan), read(build, "scannedAll"), read(build, "cleanup"),
                    read(build, "plannedAt"), read(build, "plans"));
        }

        void requireReturn() {
            check(mined >= 4 && mined <= deposit.size(), "Clay cuts=" + mined + " first observed target=" + sighted + " searches=" + searches);
            check(picked == 4 * mined, "Mined " + mined + " clay but picked up " + picked + " at the banks");
            check(returned == picked, "Picked up " + picked + " clay but returned " + returned);
        }
    }

    /** Observe the nested search, then its outer errand. All deadlines are server ticks, not scene ages. */
    private final class RetryOwner {
        private static final String CLAY = "clay_ball";
        private final SiteErrand[] seen = new SiteErrand[workers.length];
        private SiteErrand failed;
        private int owner = -1, report, delivery, shared, personal, nextRetry, reset;
        private boolean reopened;
        private String unblocked, idlePeer, repeat;

        private int deadline(Object source, String field) {
            var until = ((Map<?, ?>) read(source, field)).get(CLAY);
            return until == null ? 0 : (int) until;
        }

        void observe(MinecraftServer server) {
            int next = (int) read(build, "nextRetry");
            if (failed != null) {
                var worker = workers[owner];
                int turn = (int) read(worker, "lastTurn");
                int until = deadline(worker, "shunned");
                if (delivery == 0 && read(worker, "child") != failed) {
                    delivery = turn;
                    Olympus.LOG.info("YARD_RETRY delivered={} personal={} site={}", turn, until, deadline(build, "supplyRetry"));
                    check(tasks.assigned(crew.get(owner), worker) && turn > report && until == personal
                            && deadline(build, "supplyRetry") == shared, "Failed gather shortened a retry deadline");
                }
                // Only retryAll advances nextRetry. It clears personal misses, but leaves the shared delay in place.
                if (reset == 0 && next > nextRetry && until == 0) {
                    reset = server.getTickCount();
                    Olympus.LOG.info("YARD_RETRY retryAll={} nextRetry={} site={}", reset, next, deadline(build, "supplyRetry"));
                }
                check(reset != 0 || turn >= personal || until >= personal, "Early personal retry without retryAll");
            }
            nextRetry = next;
            for (int i = 0; i < workers.length; i++) {
                var worker = workers[i];
                if (!(read(worker, "child") instanceof SiteErrand e) || e.load().work() != SupplyPlan.Work.GATHER
                        || !CLAY.equals(e.load().item())) continue;
                int turn = (int) read(worker, "lastTurn");
                String name = crew.get(i).alias();
                if (seen[i] != e) {
                    seen[i] = e;
                    Olympus.LOG.info("YARD_RETRY gather={} turn={} count={} quick={} reset={}", name, turn, e.load().count(), e.load().quick(), reset);
                    // Bricks fetched early can be on the way with somebody who is far off. The site cannot count on those, one ball of clay each.
                    int carried = 0;
                    for (var mate : crew) if (build.away(player(server, mate).blockPosition()) > CrewStock.YARD) carried += player(server, mate).getInventory().countItem(Items.BRICK);
                    check(e.load().count() > 0 && e.load().count() <= 16 + carried, "Gather ignored the funded half: " + e.load().count() + " with " + carried + " bricks far off");
                    if (failed != null) {
                        check(turn >= shared && (i != owner || reset != 0 || turn >= personal), "Premature clay retry by " + name);
                        if (repeat == null) repeat = name;
                    }
                }
                // SiteErrand clears the nested child after report() and returns RUNNING for that shift.
                if (failed == null && !e.load().quick() && !e.called() && read(e, "child") == null
                        && (int) read(e, "misses") > 0 && read(worker, "sought") instanceof MaterialTrip trip
                        && CLAY.equals(trip.item()) && trip.searched() && e.brought(player(server, crew.get(i))) == 0) {
                    failed = e;
                    owner = i;
                    report = turn;
                    personal = deadline(worker, "shunned");
                    shared = deadline(build, "supplyRetry");
                    Olympus.LOG.info("YARD_RETRY miss={} turn={} errandTicks={} personal={} site={}", name, turn, e.ticks(turn), personal, shared);
                    check(personal == report + 4800 && shared == report + 400, "Unexpected searched miss deadlines");
                }
            }
            if (failed == null || (int) read(workers[owner], "lastTurn") < shared) return;
            if (idlePeer == null) observePeers(server);
            if (!reopened) {
                reopened = true;
                Olympus.LOG.info("YARD_RETRY siteDeadline={} unblocked={} idlePeer={} actions={}", shared, unblocked, idlePeer, build.actions());
            }
        }

        // A peer can clear the clay timers while working on something else. Never ask the planner for another job.
        private void observePeers(MinecraftServer server) {
            for (int i = 0; i < workers.length; i++) {
                if (i == owner) continue;
                var agent = crew.get(i);
                var worker = workers[i];
                int now = (int) read(worker, "lastTurn");
                if (now < shared || deadline(worker, "shunned") > now || deadline(build, "supplyRetry") > now
                        || ((EmptyTrips) read(build, "empties")).wait(CLAY, now) > 0 || !tasks.assigned(agent, worker)) continue;
                if (unblocked == null) unblocked = agent.alias();
                var p = player(server, agent);
                if (SchematicBuild.betweenJobs(worker, p) && now >= (int) read(worker, "nextErrand")
                        && p.onGround() && SchematicSupply.fieldReady(p) && Protection.permits(p, p.blockPosition())) {
                    idlePeer = agent.alias();
                    Olympus.LOG.info("YARD_RETRY idlePeer={} turn={}", idlePeer, now);
                    return;
                }
            }
        }

        boolean complete() {
            if (failed != null && (delivery == 0 || !reopened)) return false;
            Olympus.LOG.info("YARD_RETRY windows=4 owner={} report={} delivery={} personal={} site={} retryAll={} unblocked={} idlePeer={} nextGather={}",
                    owner < 0 ? "none" : crew.get(owner).alias(), report, delivery, personal, shared, reset, unblocked, idlePeer, repeat);
            return true;
        }
    }

    /** Read the worker's actual dispatch without asking it to choose a task. */
    private static boolean dispatched(Skill worker) {
        return read(worker, "expedition") instanceof MaterialTrip trip && trip == read(worker, "child")
                && trip.item().equals("spruce_log") && !trip.homebound();
    }

    private static Object read(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }
}
