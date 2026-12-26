package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** A late fourth hand owns the only stair stack. -PlabCase=moss adds a competing bill to the same yard. */
public final class StairDispatchProbe implements SiteLab {
    private static final boolean COMPETE = "moss".equals(System.getProperty("olympus.test.labCase"));
    private static final String ITEM = "cobbled_deepslate_stairs", MOSS = "moss_block", WALL = "mossy_cobblestone";
    private static final String STATE = "minecraft:" + ITEM + "[facing=south,half=bottom,shape=straight,waterlogged=false]";
    private static final int DUE = 19, STOCK = 20, LENGTH = 14, JOIN = 40, LIMIT = 2200;
    private static final BlockPos BASE = new BlockPos(200, SiteStage.FLOOR, 144), ORIGIN = BASE.below(2);
    private static final BlockPos ROW = BASE.south(11).above(4), RUNNER = BASE.east(5).north(6);
    // The nearest row must clear both the four-block yard margin and the twelve-block settlement buffer.
    private static final BlockPos BED = RUNNER.north(13).below();
    private static final List<BlockPos> PATCH = BlockPos.betweenClosedStream(BED.west(4).north(3), BED.east(4).south(2))
            .map(BlockPos::immutable).toList();
    private final Hand runner = new Hand("Demeter", RUNNER);
    private final Hand carrier = new Hand("Hermes", BASE.east(9).south(5));
    private final List<Hand> hands = List.of(runner, new Hand("Atlas", BASE.east(3).south(5)),
            new Hand("Athena", BASE.east(16).south(10).above(4)), carrier);
    private final List<Agent> crew = hands.stream().map(h -> h.agent).toList();
    private final BitSet stairs = new BitSet();
    private Tasks tasks;
    private SchematicBuild site;
    private BlockState stair;
    private Method ready;
    private int settle, age, firstReady, firstFace, firstOpen, firstClaim, firstPayment, firstTrip, departure, freight;
    private int paid, claimed, peakClaims, peakMisses, open, settledSince;
    private boolean contested;

    @Override public int limit() { return LIMIT + 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (settle == 0) {
            if (!SiteStage.here(server, crew)) return false;
            for (var agent : crew) command.accept("mode " + agent.alias() + " manual");
            stage(server);
            settle++;
            return false;
        }
        if (site == null) {
            // Both cases wait for the same normal, shared field observation. No coordinates supplied to workers.
            if (++settle < 120 || settle % 20 != 0) return false;
            var at = runner.start;
            var report = tasks.claims().vision.forage.lead(MOSS, at.getX(), at.getZ(), at.getX(), at.getZ(),
                    Sight.VIEW, server.getTickCount());
            var recipes = SchematicRecipes.capture(server);
            if (report == null || !tasks.routes(recipes).source(MOSS)) {
                check(settle < 800, "Setup failed before dispatch, no witnessed moss source");
                return false;
            }
            var seen = new BlockPos(report.x(), report.y(), report.z());
            check(MOSS.equals(report.item()) && PATCH.contains(seen)
                    && Sight.hits(Sight.ray(runner.p, Vec3.atBottomCenterOf(seen).add(0, .999, 0)), seen),
                    "Unexpected or hidden source " + report);
            order(recipes);
            check(standing(server.overworld()) == 0 && site.verified() == 0 && tasks.activeCount() == 0
                    && tasks.storage().entries().isEmpty(), "Dirty start");
            for (var h : hands) if (h != carrier) h.join();
            Olympus.LOG.info("STAIR_DISPATCH_START moss={} source={} floor={} row={} due={} crew=3", COMPETE,
                    report, BASE.getY() - 1, ROW, site.due());
            return false;
        }
        age++;
        observe(server.getTickCount());
        if (age == JOIN) {
            check(tasks.activeCount() == 3 && firstTrip == 0 && site.due().getOrDefault(ITEM, 0) == DUE
                    && runner.available() && carrier.held() == STOCK, "No simultaneous choice at late arrival " + summary());
            carrier.join();
            Olympus.LOG.info("STAIR_DISPATCH_JOIN age={} feet={} runner={} stock={} open={} claimed={}",
                    age, carrier.feet(), runner.feet(), carrier.held(), open, claimed);
        }
        int held = 0, used = 0;
        for (var h : hands) {
            if (h.worker != null) h.sample();
            held += h.held();
            used += h.used();
        }
        check(held + used <= STOCK && paid <= used && used <= DUE, "Unfunded stair " + summary());
        // A gift in flight or a receipt waiting for verification is not a settled balance.
        boolean balanced = held + used == STOCK && paid == used;
        if (!balanced) settledSince = 0;
        else if (settledSince == 0) settledSince = age;
        if (age % 300 == 0) Olympus.LOG.info("STAIR_DISPATCH_WATCH {} work={}", summary(), site.actions());
        boolean observed = firstPayment > 0 && (!COMPETE || departure > 0)
                && age >= Math.max(firstPayment, departure) + 100;
        if (age < LIMIT && !(observed && balanced && age - settledSince >= 10)) return false;
        int actual = standing(server.overworld());
        Olympus.LOG.info("LAB_RESULT stair-dispatch {} standing={} held={} used={} due={} deferrals={}",
                summary(), actual, held, used, site.due(), site.stats().reasons(4));
        check(balanced && actual == paid && site.due().getOrDefault(ITEM, 0) == DUE - paid, "Unsettled stair stock");
        check(firstReady > 0 && firstFace > 0 && firstClaim > 0, "No observed upper work opportunity");
        check(!COMPETE || contested && firstTrip > JOIN && departure > firstTrip, "No competing moss trip while stairs due");
        check(freight == 0, "Sole stair stock left on a moss trip before any stair was paid");
        check(firstPayment > JOIN, "No paid upper stair within the observation window");
        return true;
    }

    // Disposable setup only. Four full-width single rises with a level working aisle on either side of the row.
    private void stage(MinecraftServer server) {
        var level = server.overworld();
        for (int z = 7; z <= 17; z++) for (int x = -4; x < DUE + 4; x++) {
            int rise = Math.min(Math.min(z - 6, 18 - z), Math.min(4, Math.min(x + 5, DUE + 4 - x)));
            for (int y = 0; y < rise; y++) level.setBlock(BASE.offset(x, y, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        }
        for (var at : PATCH) {
            level.getChunkAt(at);
            check(level.getBlockState(at).is(Blocks.GRASS_BLOCK) && level.isEmptyBlock(at.above())
                    && level.setBlockAndUpdate(at, Blocks.MOSS_BLOCK.defaultBlockState()), "Bad bed " + at);
        }
        for (var h : hands) {
            h.p = SiteStage.player(server, h.agent);
            SiteStage.put(h.p, h.start);
            SiteStage.kit(h.p, h == carrier ? Map.of(ITEM, STOCK) : h == runner ? Map.of("cobblestone", 33) : Map.of());
            h.before = h.uses();
            h.picked = h.pickups();
            h.damage = h.p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        }
    }

    private void order(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[DUE * LENGTH * 7];
        Arrays.fill(cells, (short) -1);
        int row = (6 * LENGTH + 11) * DUE;
        Arrays.fill(cells, row, row + DUE, (short) 0);
        if (COMPETE) for (int z = 0; z < 3; z++) {
            int from = (2 * LENGTH + z) * DUE;
            Arrays.fill(cells, from, from + 11, (short) 1);
        }
        int count = DUE + (COMPETE ? 33 : 0);
        var model = new SchematicFile.Model("schem", DUE, 7, LENGTH, List.of(STATE, "minecraft:" + WALL), cells,
                count, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1, null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-Stair-Dispatch.schem", model, recipes, Map.of());
        stair = SiteStage.state(STATE);
        for (int i = 0; i < plan.targets.size(); i++) if (plan.targets.get(i).item().equals(ITEM)) stairs.set(i);
        check(stairs.cardinality() == DUE && plan.targets.size() == count && plan.report.unsupported() == 0
                && plan.report.impossible() == 0, "Bad stair order " + plan.report);
        site = new SchematicBuild(plan, ORIGIN, crew, tasks, new SchematicArchive(Path.of("stair-dispatch.json")), recipes, null);
        tasks.claims().reserveYard(site, site.area());
        check(site.due().equals(COMPETE ? Map.of(ITEM, DUE, WALL, 33) : Map.of(ITEM, DUE)), "Wrong bill");
        for (var at : PATCH) check(!tasks.claims().inYard(at) && !tasks.claims().nearSettlement(at)
                && !tasks.claims().building(at) && Protection.permits(runner.p, at), "Excluded moss source " + at);
        try {
            ready = SchematicBuild.class.getDeclaredMethod("ready", int.class, int.class);
            ready.setAccessible(true);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    // Observe the selector's cached face result. Never run facing(), request a turn, clear a wait or change a claim.
    private void observe(int now) {
        if (!(boolean) field(site, "scannedAll")) return;
        BitSet done = field(site, "done"), busy = field(site, "busy"), parked = field(site, "parked");
        BitSet receipts = field(site, "paidHere");
        int[] below = field(site, "beneath"), due = field(site, "facesDue"), tries = field(site, "tries");
        byte[] faces = field(site, "faces");
        SiteStations stations = field(site, "stations");
        int readyCount = 0, faced = 0, jobs = 0, attempts = 0, confirmed = 0;
        open = 0;
        for (int t = stairs.nextSetBit(0); t >= 0; t = stairs.nextSetBit(t + 1)) {
            if (done.get(t)) {
                check(receipts.get(t), "Unexpected prefilled stair " + t);
                confirmed++;
                continue;
            }
            attempts += tries[t];
            boolean face = due[t] > now && faces[t] == 0;
            if (face) faced++;
            if (busy.get(t)) { jobs++; continue; }
            // ready() can expire a parked target or examine passes over an unfinished base.
            // Only sample the pure branch on this row, with neither condition present.
            if (parked.get(t) || below[t] >= 0 && !done.get(below[t])) continue;
            try {
                if (!(boolean) ready.invoke(site, t, now)) continue;
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            readyCount++;
            if (face && !stations.others(-1, t, now)) open++;
        }
        if (firstReady == 0 && readyCount > 0) firstReady = age;
        if (firstFace == 0 && faced > 0) firstFace = age;
        if (firstOpen == 0 && open > 0) firstOpen = age;
        if (firstClaim == 0 && jobs > 0) firstClaim = age;
        if (firstPayment == 0 && confirmed > 0) firstPayment = age;
        peakClaims = Math.max(peakClaims, jobs);
        if (age == firstReady || age == firstFace || age == firstOpen || age == firstClaim
                || confirmed != paid || attempts > peakMisses && peakMisses < 5)
            Olympus.LOG.info("STAIR_DISPATCH_ROW age={} ready={} faced={} open={} claimed={} misses={} paid={} carrier={}",
                    age, readyCount, faced, open, jobs, attempts, confirmed, carrier.status());
        claimed = jobs;
        paid = confirmed;
        peakMisses = Math.max(peakMisses, attempts);
    }

    private int standing(ServerLevel level) {
        int count = 0;
        for (int x = 0; x < DUE; x++) {
            var at = ROW.east(x);
            check(level.isLoaded(at) && level.getBlockState(at.below()).is(Blocks.STONE_BRICKS), "No support " + at);
            var state = level.getBlockState(at);
            check(state.isAir() || state.equals(stair), "Wrong state " + at + " " + state);
            if (!state.isAir()) count++;
        }
        return count;
    }

    private final class Hand {
        final Agent agent;
        final BlockPos start;
        EntityPlayerMPFake p;
        Skill worker, previous;
        MaterialTrip trip;
        CrewGift gift;
        BlockPos launch;
        int before, picked, damage, lastNet, lastPickup, routes, left, climbed;

        Hand(String name, BlockPos start) {
            agent = new Agent(name, name);
            this.start = start;
        }

        void join() {
            check(feet().equals(start) && available() && Protection.permits(p, feet()) && p.onGround()
                    && held() == (this == carrier ? STOCK : 0), "Bad start " + status());
            worker = site.member(agent);
            tasks.start(agent, p, UUID.randomUUID(), worker, site::finished);
        }

        void sample() {
            check(p.isAlive() && Survival.allowed(agent, p)
                    && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage, "Unsafe " + status());
            int net = held() + used() - (this == carrier ? STOCK : 0), pickup = pickups() - picked;
            check(net <= pickup, "Stair gain without pickup " + status());
            if (climbed == 0 && start.getY() < ROW.getY() && p.onGround() && feet().getY() >= ROW.getY()) {
                climbed = age;
                Olympus.LOG.info("STAIR_DISPATCH_LEVEL age={} {}", age, status());
            }
            if (lastNet != net || lastPickup != pickup) {
                Olympus.LOG.info("STAIR_DISPATCH_PACK age={} net={} pickups={} {}", age, net, pickup, status());
                lastNet = net;
                lastPickup = pickup;
            }
            CrewGift taking = field(worker, "taking");
            if (gift != null && gift.ended() != 0) {
                Olympus.LOG.info("STAIR_DISPATCH_GIFT age={} pair={} failed={} net={} pickups={} {}", age,
                        gift.pair(), gift.failed(), net, pickup, status());
                gift = null;
            }
            if (taking != null && taking.ended() == 0 && taking.item().equals(ITEM)) gift = taking;
            Skill child = field(worker, "child");
            Object job = field(worker, "job");
            if (child != previous && job != null && ITEM.equals(field(job, "item")) && routes++ < 8)
                Olympus.LOG.info("STAIR_DISPATCH_ROUTE age={} target={} from={} next={} {}", age, (Object) field(job, "pos"),
                        previous == null ? "-" : previous.detail(), child == null ? "-" : child.detail(), status());
            previous = child;
            Skill step = child instanceof SiteErrand ? field(child, "child") : child;
            if (step instanceof MaterialTrip m && m.item().equals(MOSS)) {
                if (trip != m) {
                    trip = m;
                    launch = feet();
                    if (firstTrip == 0) firstTrip = age;
                    contested |= age > JOIN && paid < DUE && tasks.assigned(carrier.agent, carrier.worker);
                    Olympus.LOG.info("STAIR_DISPATCH_TRIP age={} parent={} heading={} open={} claims={} paid={} alternativeFit={} {}",
                            age, child instanceof SiteErrand e ? e.load() : "direct", m.heading(), open, claimed, paid,
                            hands.stream().anyMatch(h -> h != this && h.worker != null && tasks.assigned(h.agent, h.worker)
                                    && h.available()), status());
                }
                if (left == 0 && !m.homebound() && site.away(feet()) >= 8 && launch.distSqr(feet()) >= 16) {
                    left = age;
                    if (departure == 0) departure = age;
                    if (held() == STOCK && paid == 0) freight = age;
                    Olympus.LOG.info("STAIR_DISPATCH_LEFT age={} from={} away={} open={} paid={} carrier={} scout={}",
                            age, launch, site.away(feet()), open, paid, carrier.status(), status());
                }
            }
        }

        boolean available() { return SchematicSupply.fieldReady(p) && site.away(feet()) <= 12; }
        BlockPos feet() { return p.blockPosition(); }
        int held() { return p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS); }
        int uses() { return p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE_STAIRS); }
        int used() { return uses() - before; }
        int pickups() { return p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.COBBLED_DEEPSLATE_STAIRS); }
        String status() {
            return agent.alias() + " at=" + feet().toShortString() + " held=" + held() + " used=" + used()
                    + " picked=" + (pickups() - picked) + " left=" + left + " routes=" + routes + " climbed=" + climbed
                    + (worker == null ? " pending" : " idle=" + field(worker, "idle") + " " + worker.detail());
        }
    }

    private String summary() {
        return "moss=" + COMPETE + " age=" + age + " readyAt=" + firstReady + " faceAt=" + firstFace + " openAt=" + firstOpen
                + " claimAt=" + firstClaim + " peakClaims=" + peakClaims + " peakMisses=" + peakMisses + " paidAt=" + firstPayment
                + " paid=" + paid + " tripAt=" + firstTrip + " leftAt=" + departure + " freight=" + freight
                + " crew=" + hands.stream().map(Hand::status).toList();
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object owner, String name) {
        try {
            var f = owner.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(owner);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
