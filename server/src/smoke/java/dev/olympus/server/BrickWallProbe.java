package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Wrenstep's two brick blocks and one isolated wall. The portable station starts with the
 * western worker. Short and noCutter stop at dispatch. Bank follows the one-block batch to placement. */
public final class BrickWallProbe implements SiteLab {
    private static final BlockPos WALL = new BlockPos(120, SiteStage.FLOOR, 104), STATION = WALL.north(4);
    private static final List<BlockPos> ENDS = List.of(WALL.west(3), WALL.east(3));
    private static final Map<String, Integer> BILL = Map.of("bricks", 2, "brick_wall", 1);
    private final List<Agent> crew = Roster.SLOTS.stream().limit(2).map(name -> new Agent(name, name)).toList();
    private final String scene = System.getProperty("olympus.test.labCase", "standing");
    private final boolean carried = scene.equals("carried");
    private final boolean noCutter = scene.equals("noCutter");
    private final boolean shortage = scene.equals("short") || noCutter;
    private final Bank bank = scene.equals("bank") || noCutter ? new Bank() : null;
    private final Map<String, Integer> start = bank != null ? Map.of("bricks", 1, "coal", 1) : Map.of("bricks", shortage ? 1 : 2);
    private final int deadline = scene.equals("bank") ? 3400 : 1600;
    private final Skill[] workers = new Skill[2], lastStep = new Skill[2];
    private final SiteErrand[] lastErrand = new SiteErrand[2];
    private Tasks tasks;
    private SchematicBuild build;
    private StonecutterMenu preview;
    private BlockPos station;
    private Agent cutter, installer;
    private String first = "none";
    private int settle, age, attempts, errands, paid, clay, verified, uncut;
    private int directAt, requestedAt, searchAt, searchCount;

    @Override public int limit() { return deadline + 800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(carried || shortage || bank != null || scene.equals("standing"), "Unknown brick wall case " + scene);
            tasks = StockProbe.tasks();
            crew.forEach(a -> command.accept("spawn " + a.alias()));
            return false;
        }
        if (build != null) return observe(server);
        if (!SiteStage.here(server, crew)) return false;
        if (++settle == 1) {
            for (int i = 0; i < crew.size(); i++) {
                var a = crew.get(i);
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
                var p = player(server, a);
                SiteStage.put(p, ENDS.get(i).north(2));
                SiteStage.kit(p, start);
                if (carried && i == 0) SiteStage.give(p, "stonecutter", 1);
            }
            if (!carried && !noCutter) server.overworld().setBlockAndUpdate(STATION, Blocks.STONECUTTER.defaultBlockState());
        }
        if (settle == 25) begin(server);
        return false;
    }

    private void begin(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("BrickWall", 7, 1, 1, Map.of(
                BlockPos.ZERO, "minecraft:bricks", BlockPos.ZERO.east(3), "minecraft:brick_wall",
                BlockPos.ZERO.east(6), "minecraft:bricks")));
        build = new SchematicBuild(plan, ENDS.getFirst(), crew, tasks, new SchematicArchive(Path.of("brick-wall.json")),
                SchematicRecipes.capture(server), null);
        check(tasks.activeCount() == 0 && tasks.storage().entries().isEmpty() && tasks.claims().sites().isEmpty()
                && build.total() == 3 && build.verified() == 0 && build.due().equals(BILL)
                && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Bad brick order " + plan.report);
        tasks.claims().reserveYard(build, build.area());
        if (bank != null) bank.stage(server);
        for (var target : plan.targets) check(server.overworld().isEmptyBlock(build.at(target)), "Occupied target " + target);
        for (int i = 0; i < crew.size(); i++) {
            var a = crew.get(i);
            var p = player(server, a);
            var held = SchematicSupply.held(p);
            var cut = SchematicRecipes.cut("brick_wall", held);
            var visible = Workshop.withinReach(p, Blocks.STONECUTTER, at -> tasks.claims().availableStation(p, at));
            // Validate the initial stance only. The worker must choose and place its own station.
            var spot = carried && i == 0 ? SchematicSupply.bench(p, tasks.claims(), build.corner(), ENDS.getLast().east().south()) : null;
            check(p.blockPosition().equals(ENDS.get(i).north(2)) && SchematicSupply.fieldReady(p)
                    && p.getStats().getValue(Stats.ITEM_USED, Items.BRICKS) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.BRICK_WALL) == 0
                    && p.getStats().getValue(Stats.ITEM_USED, Items.STONECUTTER) == 0
                    && held.equals(carried && i == 0 ? Map.of("bricks", 2, "stonecutter", 1) : start)
                    && cut != null && cut.count() == 1 && !SchematicSupply.readyCraft("brick_wall", held)
                    && (noCutter ? Workshop.visible(p, Blocks.STONECUTTER) == null
                        : carried ? visible == null && (i != 0 || spot != null) : STATION.equals(visible)),
                    "Invalid cutter setup " + a + " " + held + " visible=" + visible + " spot=" + spot);
            Olympus.LOG.info("LAB_BRICK_START case={} agent={} at={} pack={} visible={} legalSpot={} recipe={} saved={}",
                    scene, a.alias(), p.blockPosition(), held, visible, spot, cut.id(), CutPlan.saved(cut, SchematicRecipes::crafts, 1));
            workers[i] = build.member(a);
        }
        for (int i = 0; i < crew.size(); i++)
            tasks.start(crew.get(i), player(server, crew.get(i)), UUID.randomUUID(), workers[i], build::finished);
    }

    private void watch(int i, EntityPlayerMPFake p) {
        var a = crew.get(i);
        Skill child = field(workers[i].getClass(), workers[i], "child");
        Skill step = child;
        if (step instanceof SiteErrand e) {
            if (lastErrand[i] != e) {
                lastErrand[i] = e;
                var load = e.load();
                if (++errands == 1) first = a.alias() + " " + load;
                if (load.work() == SupplyPlan.Work.GATHER && isClay(load.item())) {
                    clay++;
                    if (requestedAt == 0) requestedAt = age;
                    if (bank != null) bank.request(p, load);
                }
                Olympus.LOG.info("LAB_BRICK_ERRAND tick={} agent={} number={} load={} due={} pack={}",
                        age, a.alias(), errands, load, build.due(), SchematicSupply.held(p));
            }
            step = field(SiteErrand.class, e, "child");
        }
        if (step != lastStep[i]) {
            lastStep[i] = step;
            if (step instanceof MaterialTrip trip && isClay(trip.item())) {
                clay++;
                Olympus.LOG.info("LAB_BRICK_TRIP tick={} agent={} item={} count={}", age, a.alias(), trip.item(),
                        (Object) field(MaterialTrip.class, trip, "due"));
            }
            if (step != null && (++attempts <= 20 || clay > 0))
                Olympus.LOG.info("LAB_BRICK_STEP tick={} agent={} attempt={} job={} step={} detail={} feet={} pack={}",
                        age, a.alias(), attempts, (Object) field(workers[i].getClass(), workers[i], "job"),
                        step.getClass().getSimpleName(), step.detail(), p.blockPosition(), SchematicSupply.held(p));
        }
        // A queued load can still end before it starts. Require a live first turn in the nested or direct trip.
        if ((shortage || bank != null) && step instanceof MaterialTrip trip && isClay(trip.item()) && searchCount == 0) {
            if (requestedAt == 0) requestedAt = age;
            int turns = field(MaterialTrip.class, trip, "ticks");
            if (turns > 0 && !trip.homebound() && tasks.assigned(a, workers[i])) {
                searchCount = field(MaterialTrip.class, trip, "due");
                searchAt = age;
                Olympus.LOG.info("LAB_BRICK_SEARCH tick={} requested={} agent={} job={} load={} item={} count={} turns={} feet={} due={}",
                        age, requestedAt, a.alias(), (Object) field(workers[i].getClass(), workers[i], "job"),
                        child instanceof SiteErrand e ? e.load() : null,
                        trip.item(), searchCount, turns, p.blockPosition(), build.due());
            }
        }
        if (p.containerMenu instanceof StonecutterMenu menu) {
            check(step instanceof StonecutterCut && field(StonecutterCut.class, step, "menu") == menu,
                    "Unexpected cutter menu for " + a);
            BlockPos pos = field(StonecutterCut.class, step, "station");
            Map<GlobalPos, Skill> owners = field(Claims.class, tasks.claims(), "holders");
            check(pos != null && p.level().getBlockState(pos).is(Blocks.STONECUTTER) && Protection.permits(p, pos)
                    && owners.get(GlobalPos.of(p.level().dimension(), pos)) == step && (carried || STATION.equals(pos)),
                    "Missing or unclaimed cutter at " + pos);
            var input = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
            var result = menu.getSlot(StonecutterMenu.RESULT_SLOT).getItem();
            check(input.isEmpty() || !shortage && (bank == null || directAt > 0 && bank.crafted > 0),
                    "Direct brick diverted to cutter by " + a + " tick=" + age + " due=" + build.due());
            if (result.is(Items.BRICK_WALL) && preview != menu) {
                check(preview == null, "Second wall preview");
                check(input.is(Items.BRICKS) && input.getCount() == 1 && result.getCount() == 1
                        && p.getInventory().countItem(Items.BRICK_WALL) == 0, "Expected one paid cut");
                preview = menu;
                cutter = a;
                station = pos;
                uncut = p.getInventory().countItem(Items.BRICKS);
                Olympus.LOG.info("LAB_BRICK_MENU tick={} owner={} station={} input={} result={}", age, a.alias(), pos, input, result);
            }
        } else if (a.equals(cutter) && paid == 0) {
            check(p.containerMenu == p.inventoryMenu && !preview.hasInputItem() && p.getInventory().countItem(Items.BRICKS) == uncut
                    && p.getInventory().countItem(Items.BRICK_WALL) == 1
                    && tasks.claims().availableStation(p, station), "Unconfirmed cut for " + a);
            paid++;
            Olympus.LOG.info("LAB_BRICK_PAID tick={} owner={} pack={}", age, a.alias(), SchematicSupply.held(p));
        }
    }

    private static boolean isClay(String item) { return item.equals("clay_ball") || item.equals("clay"); }

    /** Both controls have a real crew furnace, one coal per pack and a continuous exposed
     * seam on grass. No target or report is supplied to either worker. */
    private final class Bank {
        private static final BlockPos OVEN = WALL.north(2), BANK = WALL.north(40);
        private final List<BlockPos> seam = BlockPos.betweenClosedStream(BANK.west(4), BANK.east(4)).map(BlockPos::immutable).toList();
        private final MaterialTrip[] lastTrip = new MaterialTrip[2];
        private final int[] pickups = new int[2], carrying = new int[2];
        private int requests, requested, trips, sighted, mined, picked, returned, charged, fired, taken, crafted;
        private int operator = -1;

        void stage(MinecraftServer server) {
            var level = server.overworld();
            var owner = player(server, crew.getFirst());
            var claims = tasks.claims();
            int now = server.getTickCount();
            var site = SiteKiln.cell(build.corner());
            check(claims.loads.install(site, owner.getUUID(), 1, now) && level.isEmptyBlock(OVEN)
                    && level.setBlockAndUpdate(OVEN, Blocks.FURNACE.defaultBlockState()), "Cannot stage crew furnace");
            claims.kilns.placed(owner, OVEN);
            var kiln = claims.loads.at(SiteKiln.cell(OVEN));
            check(kiln != null && claims.loads.free(site, SiteKiln.cell(owner.blockPosition()), now) == kiln
                    && FieldKilns.crews(level, OVEN) && level.getBlockEntity(OVEN) instanceof FurnaceBlockEntity oven
                    && oven.isEmpty(), "Expected a free empty furnace at " + OVEN);
            for (var at : seam) {
                check(Protection.permits(owner, at) && !claims.nearSettlement(at) && !claims.inYard(at)
                        && !claims.building(at) && !claims.building(at.above()) && level.isEmptyBlock(at)
                        && level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK)
                        && level.setBlockAndUpdate(at, Blocks.CLAY.defaultBlockState()), "Invalid bank at " + at);
            }
            for (var agent : crew) {
                var p = player(server, agent);
                check(Protection.permits(p, OVEN) && claims.availableStation(p, OVEN) && p.isWithinBlockInteractionRange(OVEN, 0)
                        && Sight.sees(p, OVEN) && Sight.sees(p, BANK.offset(p.getBlockX() - BANK.getX(), 0, 0)),
                        "Obstructed setup for " + agent);
            }
            Olympus.LOG.info("LAB_BRICK_BANK case={} at={} cells={} oven={} owner={} bill={}", scene, BANK, seam.size(), OVEN, site, build.due());
        }

        void request(EntityPlayerMPFake p, SupplyPlan.Load load) {
            if (++requests == 1) requested = load.count();
            var available = Workshop.withinReach(p, Blocks.STONECUTTER, at -> tasks.claims().availableStation(p, at));
            Olympus.LOG.info("LAB_BRICK_DEMAND tick={} worker={} request={} wanted={} expected={} cutter={} due={}",
                    age, p.getScoreboardName(), requests, load.count(), noCutter ? 24 : 4, available, build.due());
        }

        void watch(int i, EntityPlayerMPFake p) {
            var name = crew.get(i).alias();
            var feet = p.blockPosition();
            Skill step = lastStep[i];
            if (step instanceof MaterialTrip main && field(MaterialTrip.class, main, "child") instanceof MaterialTrip side) step = side;
            if (step instanceof MaterialTrip trip && isClay(trip.item()) && (int) field(MaterialTrip.class, trip, "ticks") > 0) {
                if (lastTrip[i] != trip) {
                    lastTrip[i] = trip;
                    trips++;
                    Olympus.LOG.info("LAB_BRICK_ROUTE tick={} worker={} trip={} feet={} heading={} count={} due={}",
                            age, name, trips, feet, trip.heading(), (Object) field(MaterialTrip.class, trip, "due"), build.due());
                }
                if (sighted == 0 && field(MaterialTrip.class, trip, "target") instanceof OutcropSight.Find find && seam.contains(find.pos())) {
                    sighted = age;
                    Olympus.LOG.info("LAB_BRICK_SIGHT tick={} worker={} at={} feet={}", age, name, find.pos(), feet);
                }
            }
            int count = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.CLAY_BALL);
            int held = p.getInventory().countItem(Items.CLAY_BALL);
            if (count > pickups[i]) {
                int got = count - pickups[i];
                pickups[i] = count;
                if (feet.closerThan(BANK, 9)) {
                    picked += got;
                    carrying[i] += got;
                }
                Olympus.LOG.info("LAB_BRICK_PICKUP tick={} worker={} got={} bankTotal={} held={} feet={}", age, name, got, picked, held, feet);
            }
            if (carrying[i] > 0) {
                check(held >= carrying[i], "Lost clay en route at " + feet);
                if (build.away(feet) <= 6 && Math.abs(feet.getY() - WALL.getY()) <= 1 && p.onGround()) {
                    returned += carrying[i];
                    Olympus.LOG.info("LAB_BRICK_RETURN tick={} worker={} load={} returned={} feet={} pack={}",
                            age, name, carrying[i], returned, feet, SchematicSupply.held(p));
                    carrying[i] = 0;
                }
            }
        }

        void observe(MinecraftServer server, int used, int placed, int blocks, int walls) {
            var level = server.overworld();
            var oven = (FurnaceBlockEntity) level.getBlockEntity(OVEN);
            var kiln = tasks.claims().loads.at(SiteKiln.cell(OVEN));
            check(oven != null && kiln != null && level.getBlockState(STATION).is(Blocks.STONECUTTER), "Lost workshop at " + age);
            int cuts = 0, clayHeld = 0, loose = 0, made = 0, coal = 0;
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, crew.get(i));
                cuts += p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY);
                made += p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BRICKS);
                clayHeld += p.getInventory().countItem(Items.CLAY_BALL);
                loose += p.getInventory().countItem(Items.BRICK);
                coal += p.getInventory().countItem(Items.COAL);
                if (p.containerMenu instanceof FurnaceMenu menu && menu.getSlot(0).container == oven) {
                    check(tasks.claims().inUse(p, OVEN) && tasks.claims().loads.visited(kiln.at), "Unclaimed furnace");
                    operator = i;
                }
            }
            if (directAt == 0 && used == 2 && build.verified() == 2) {
                check(ENDS.stream().allMatch(at -> level.getBlockState(at).is(Blocks.BRICKS)), "Missing direct blocks");
                directAt = age;
            }
            if (cuts != mined) {
                mined = cuts;
                check(seam.stream().filter(level::isEmptyBlock).count() == cuts, "Clay mine count disagrees with source");
                Olympus.LOG.info("LAB_BRICK_MINED tick={} mined={} picked={} requested={} trips={}", age, cuts, picked, requested, trips);
            }
            // Keep the first physical return visible even when the planner requested the table batch.
            if (returned > 0) check(searchCount == 4 && trips == 1 && mined == 1 && picked == 4 && returned == 4,
                    "Wrong clay run " + summary());
            var raw = oven.getItem(0);
            var fuel = oven.getItem(1);
            var out = oven.getItem(2);
            boolean lit = level.getBlockState(OVEN).getValue(BlockStateProperties.LIT);
            if (charged == 0 && lit) {
                check(operator >= 0 && returned == 4 && raw.is(Items.CLAY_BALL) && raw.getCount() == 4 && clayHeld == 0
                        && fuel.isEmpty() && coal == 1 && out.isEmpty() && kiln.total() == 4 && "brick".equals(kiln.product()),
                        "Unpaid furnace charge " + summary());
                charged = age;
                Olympus.LOG.info("LAB_BRICK_LIT tick={} worker={} input=4 coal=1 receipt={}", age, crew.get(operator).alias(), kiln.total());
            }
            if (charged > 0 && taken == 0) {
                if (fired == 4 && out.isEmpty()) {
                    check(oven.isEmpty() && kiln.total() == 0 && loose == 4
                            && player(server, crew.get(operator)).getInventory().countItem(Items.BRICK) == 4,
                            "Missing paid furnace pickup " + summary());
                    taken = age;
                    Olympus.LOG.info("LAB_BRICK_TAKEN tick={} worker={} bricks={}", age, crew.get(operator).alias(), loose);
                } else {
                    check((raw.isEmpty() || raw.is(Items.CLAY_BALL)) && (out.isEmpty() || out.is(Items.BRICK))
                            && raw.getCount() + out.getCount() == 4 && kiln.total() == 4 && out.getCount() >= fired,
                            "Changed furnace load " + summary());
                    if (out.getCount() != fired) Olympus.LOG.info("LAB_BRICK_FIRED tick={} output={}", age, out.getCount());
                    fired = out.getCount();
                }
            }
            if (crafted == 0 && made == 1 && blocks == 1) {
                check(taken > 0 && loose == 0 && directAt > 0, "Unpaid grid craft " + summary());
                crafted = age;
                Olympus.LOG.info("LAB_BRICK_GRID tick={} blocks={} loose={}", age, blocks, loose);
            }
            check(clayHeld <= picked && (taken > 0 || loose == 0) && made <= 1 && blocks + used <= 2 + made && walls + placed <= paid
                    && (paid > 0 || build.due().getOrDefault("brick_wall", 0) == 1 && level.isEmptyBlock(WALL)),
                    "Premature wall credit " + summary());
            if (paid > 0) check(oven.isEmpty() && kiln.total() == 0 && clayHeld == 0 && loose == 0 && coal == 1 && made == 1,
                    "Unbalanced wall payment " + summary());
            if (age % 200 == 0) Olympus.LOG.info("LAB_BRICK_PROGRESS {} actions={}", summary(), build.actions());
        }

        private String summary() {
            return "tick=" + age + " direct=" + directAt + " requests=" + requests + " first=" + requested + " trips=" + trips
                    + " search=" + searchCount + " sighted=" + sighted + " mined=" + mined + " picked=" + picked
                    + " returned=" + returned + " lit=" + charged + " fired=" + fired + " taken=" + taken + " grid=" + crafted
                    + " cut=" + paid + " due=" + build.due();
        }

        void requirePaid() {
            check(directAt > 0 && trips == 1 && searchCount == 4 && (requests == 0 || requested == 4)
                    && sighted > 0 && mined == 1 && picked == 4 && returned == 4 && charged > 0 && fired == 4
                    && taken > charged && crafted >= taken && paid == 1, "Incomplete bank run " + summary());
            Olympus.LOG.info("LAB_BRICK_BATCH {}", summary());
        }
    }

    private boolean observe(MinecraftServer server) {
        age++;
        int blocks = 0, walls = 0, used = 0, placed = 0, installs = 0;
        for (int i = 0; i < crew.size(); i++) {
            var a = crew.get(i);
            var p = player(server, a);
            check(p != null && Survival.allowed(a, p) && p.level() == server.overworld(), "Lost " + a);
            watch(i, p);
            var stats = p.getStats();
            var pack = p.getInventory();
            blocks += pack.countItem(Items.BRICKS);
            walls += pack.countItem(Items.BRICK_WALL);
            used += stats.getValue(Stats.ITEM_USED, Items.BRICKS);
            placed += stats.getValue(Stats.ITEM_USED, Items.BRICK_WALL);
            installs += stats.getValue(Stats.ITEM_USED, Items.STONECUTTER);
            if (installer == null && stats.getValue(Stats.ITEM_USED, Items.STONECUTTER) > 0) {
                installer = a;
                check(carried && pack.countItem(Items.STONECUTTER) == 0, "Unexpected station payment");
                Olympus.LOG.info("LAB_BRICK_INSTALL tick={} agent={} feet={}", age, a.alias(), p.blockPosition());
            }
            if (bank != null) bank.watch(i, p);
            if (bank == null || shortage) check(pack.countItem(Items.BRICK) == 0 && pack.countItem(Items.CLAY_BALL) == 0
                    && stats.getValue(Stats.BLOCK_MINED, Blocks.CLAY) == 0, "Extra clay or brick for " + a);
        }
        if (bank != null && !noCutter) bank.observe(server, used, placed, blocks, walls);
        if (shortage) {
            check(blocks + used <= 2 && walls == 0 && placed == 0 && preview == null && paid == 0
                    && build.due().getOrDefault("brick_wall", 0) == 1 && build.prefilled() == 0
                    && server.overworld().isEmptyBlock(WALL), "Unearned wall or extra stock at " + age + " due=" + build.due());
            if (directAt == 0 && used == 2 && build.verified() == 2) directAt = age;
        }
        // An empty worker can start the search while its teammate finishes the second placement.
        boolean done = build.verified() == 3 || !build.active() || age >= deadline
                || (shortage ? searchAt > 0 && directAt > 0 : bank == null && clay > 0);
        if (done || verified != build.verified() || age % 200 == 0) {
            verified = build.verified();
            Olympus.LOG.info("LAB_BRICK case={} tick={} verified={} clicks={} used={} wallsPlaced={} blocks={} walls={} paid={} installer={} station={} attempts={} first={} clay={} actions={}",
                    scene, age, verified, build.clicks(), used, placed, blocks, walls, paid, installer, station, attempts, first, clay, build.actions());
        }
        if (!done) return false;
        var level = server.overworld();
        if (shortage) {
            check(directAt > 0 && searchCount > 0 && used == 2 && blocks == 0 && verified == 2 && build.clicks() == 2
                    && build.due().equals(Map.of("brick_wall", 1)) && installs == 0
                    && (noCutter ? searchCount == 24 && (bank.requests == 0 || bank.requested == 24) && level.isEmptyBlock(STATION)
                        : level.getBlockState(STATION).is(Blocks.STONECUTTER))
                    && ENDS.stream().allMatch(at -> level.getBlockState(at).is(Blocks.BRICKS)),
                    "Expected two paid blocks and a real clay search tick=" + age + " direct=" + directAt
                            + " requested=" + requestedAt + " count=" + searchCount + " first=" + first + " due=" + build.due());
            Olympus.LOG.info("LAB_RESULT scene=brickWall case={} tick={} direct={} requested={} search={} count={} verified=2 cuts=0 due={}",
                    scene, age, directAt, requestedAt, searchAt, searchCount, build.due());
            return true;
        }
        if (bank != null) bank.requirePaid();
        check((bank != null || clay == 0) && paid == 1 && installs == (carried ? 1 : 0)
                && blocks == (bank != null ? 0 : 1) && walls == 0 && used == 2 && placed == 1
                && verified == 3 && build.clicks() == 3 && build.prefilled() == 0 && build.due().isEmpty()
                && level.getBlockState(WALL).is(Blocks.BRICK_WALL) && ENDS.stream().allMatch(at -> level.getBlockState(at).is(Blocks.BRICKS)),
                "Brick wall " + scene + " tick=" + age + " paid=" + paid + " clay=" + clay + " first=" + first + " due=" + build.due());
        Olympus.LOG.info("LAB_RESULT scene=brickWall case={} tick={} cutter={} verified=3 paid=1 retained={} clay={}",
                scene, age, cutter.alias(), blocks, bank == null ? 0 : bank.returned);
        return true;
    }
}
