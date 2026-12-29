package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Two orders and a restart in the middle, over two starts of the server in one disposable world. The first start plays until
 * a furnace burns, a temporary block stands and both crews have built something, lets snow fall into the rooms, and stops.
 * The second start does nothing but watch: the shipped server has to read its receipts, call crews and finish both.
 * {@link SiteAudit} judges by the blocks, the packs and the receipts on disk alone.
 * {@code -PtwinCase=plain} (default) has the staging, kit, seed and budget of {@link TwinSitesProbe}, so the numbers compare.
 * {@code small} is a workshop to build from raw stone and sand beside the cottage's last twelve cells, with six residents.
 * {@code -PtwinStop=crash} hands the second start the receipts as they were 200 ticks before the stop, as after a power cut.
 * The budget {@code -PtwinTicks} counts the work of both starts together. The time the server is down and the ticks until its
 * crew is back count for neither and are printed apart. A run that uses the budget up has TIMED OUT.
 */
public final class TwinRestartProbe implements SiteLab {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean SAVE = "save".equals(System.getProperty("olympus.test.twinBoot"));
    private static final String CASE = System.getProperty("olympus.test.twinCase", "plain");
    private static final boolean SMALL = CASE.equals("small"), CRASH = "crash".equals(System.getProperty("olympus.test.twinStop"));
    private static final long SEED = Long.getLong("olympus.test.twinSeed", 1);
    private static final int BUDGET = Integer.getInteger("olympus.test.twinTicks", SMALL ? 8_000 : 36_000);
    private static final float RATE = Float.parseFloat(System.getProperty("olympus.test.twinRate", SMALL ? "200" : "400"));
    /** Ticks for the crew to join. After that the first start waits this long for its moment, then stops without it. */
    private static final int JOIN = 3_000, MOMENT = Integer.getInteger("olympus.test.twinMoment", SMALL ? 4_000 : 12_000);
    private static final int LAG = 200;
    /** A builder writes temporary blocks down every 100 ticks. The scene looks every 10, and the disk takes a moment. */
    private static final int WRITTEN = 120;
    private static final Path BEFORE = Path.of("twin-before.json"), PAUSE = Path.of("twin-pause.json"), OLD = Path.of("twin-receipts-old.json");

    /** What the first start hands to the second, apart from the snapshot of the ground. */
    private record Pause(int ticks, Map<String, Part> parts, List<int[]> temporary, long wall, Map<String, Double> worth, String moment) {}

    /** The work on one order during the first start. {@code gap} is how long nothing new had stood there when the server stopped. */
    private record Part(int stood, int finished, int longest, int gap, int paid, int noClick, int cannotReach, int up, int down, int faces, int walk) {}

    /** What the scene saw of one order. */
    private static final class Site {
        final SiteAudit.Order order;
        final List<SchematicBuild> builds = new ArrayList<>();
        int stood, changed, longest, resumed = -1, finished = -1;
        Part first = new Part(0, -1, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        List<SiteAudit.Problem> premature = List.of();
        Site(SiteAudit.Order order) { this.order = order; }
        /** As {@link TwinStage.Order#name} has it. */
        String name() { return order.name().replaceAll("^Twin-|\\.schem$", ""); }
        int sum(java.util.function.ToIntFunction<SiteStats> counter) { return builds.stream().mapToInt(b -> counter.applyAsInt(b.stats())).sum(); }
        /** Both starts so far. */
        Part part(int ticks) {
            return new Part(stood, first.finished >= 0 ? first.finished : finished, longest, ticks - changed, first.paid + sum(SiteStats::paid),
                    first.noClick + sum(s -> s.deferrals("no reachable click")), first.cannotReach + sum(s -> s.deferrals("cannot reach")),
                    first.up + sum(SiteStats::scaffoldUp), first.down + sum(SiteStats::scaffoldDown), first.faces + sum(SiteStats::faces),
                    first.walk + (int) sum(s -> (int) s.spent(SiteStats.Use.WALK)));
        }
    }

    private final List<Agent> crew = Roster.SLOTS.subList(0, SMALL ? 6 : Roster.SLOTS.size()).stream().map(s -> new Agent(s, s)).toList();
    private final List<Site> sites = new ArrayList<>();
    private final LinkedHashSet<BlockPos> carried = new LinkedHashSet<>();
    /** What was laid too shortly before the power cut for any receipt. Nobody can know whose it is, so it may stay. All others count. */
    private final LinkedHashSet<BlockPos> knownOpen = new LinkedHashSet<>();
    /** First start before a power cut: since when each temporary block stands, and the receipts that the second start will get. */
    private final Map<BlockPos, Integer> laid = new LinkedHashMap<>();
    private List<SchematicArchive.Site> old = List.of();
    private int copied;
    private record Receipts(List<SchematicArchive.Site> sites) {}
    private SiteAudit audit;
    private Pause pause;
    private boolean called, counted;
    private long downtime;
    private int waited, joining, ticks, settled = -1;

    @Override public int limit() { return JOIN + BUDGET + 2_000; }

    /** Bricks, panes and a roof out of stone, sand and coal that lie in the packs, and a pair of chests. */
    static SchematicProbe.Spec workshop() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 6; z++) {
            b.put(new BlockPos(x, 0, z), "minecraft:stone_bricks");
            b.put(new BlockPos(x, 4, z), "minecraft:spruce_planks");
            if (x > 0 && x < 6 && z > 0 && z < 5 || x == 3 && z == 0) continue;
            for (int y = 1; y <= 3; y++) b.put(new BlockPos(x, y, z), y == 2 && (x == 3 || z == 2 || z == 3) ? "minecraft:glass" : "minecraft:stone_bricks");
        }
        b.put(new BlockPos(3, 3, 0), "minecraft:stone_bricks");
        for (int x : new int[]{2, 3}) b.put(new BlockPos(x, 1, 4), "minecraft:chest[facing=north,type=" + (x == 2 ? "left" : "right") + ",waterlogged=false]");
        return new SchematicProbe.Spec("Twin-workshop", 7, 5, 6, b);
    }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            TwinStage.check(SMALL || CASE.equals("plain"), "Unknown case " + CASE);
            server.tickRateManager().setTickRate(SAVE ? 100 : RATE);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            // The scene makes its own weather, so that every layer of snow is accounted for.
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            if (SAVE) {
                level.getGameRules().set(GameRules.RESPAWN_RADIUS, 4, server);
                level.setRespawnData(LevelData.RespawnData.of(level.dimension(), TwinStage.LODGE.offset(6, 0, 26), 0, 0));
            } else reopen(server, level);
            // Residents join on demand, as when the owner opens the server again.
            for (var agent : crew) command.accept("spawn " + agent.alias());
            return false;
        }
        if (SAVE && sites.isEmpty()) {
            TwinStage.check(++waited < JOIN, "The crew did not join");
            if (list.getPlayerCount() < crew.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            stage(server, level);
            return false;
        }
        // The second start waits for its residents as the first one did. Its work begins with the first order that is taken up again.
        if (!SAVE && ticks == 0 && (list.getPlayerCount() < crew.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround()))
                && SiteAudit.jobs().isEmpty()) {
            TwinStage.check(++joining < JOIN, "The crew did not come back");
            return false;
        }
        ticks++;
        observe(level);
        if (ticks % 200 == 0) report();
        return SAVE ? save(server, level) : resumed(server, level);
    }

    private List<TwinStage.Order> orders(MinecraftServer server) {
        var cottage = TwinStage.cottage(server);
        return SMALL ? List.of(TwinStage.order(server, workshop(), TwinStage.COTTAGE.offset(-14, 0, 0), Map.of()), cottage)
                : List.of(TwinStage.lodge(server), cottage);
    }

    private void audit(ServerLevel level, List<TwinStage.Order> orders) {
        audit = new SiteAudit(level, List.of(
                // Raw stone and sand are in the packs or in the ground of the scene and nowhere else. Four sand make a sandstone.
                new SiteAudit.Material("sand", Map.of("sand", 1.0, "glass", 1.0, "sandstone", 4.0), 0),
                // Only to compare before and after the stop. A tool wears out, and the knoll lies beyond the field.
                new SiteAudit.Material("stone", Map.of("stone", 1.0, "cobblestone", 1.0, "stone_bricks", 1.0, "furnace", 8.0), Double.MAX_VALUE)));
        for (var order : orders) audit.house(order.plan(), order.origin());
        // The beach, down to the sandstone under it.
        if (!SMALL) audit.source(TwinStage.BEACH.offset(-1, -4, -1), TwinStage.BEACH.offset(28, 3, 14));
        for (var order : audit.orders()) sites.add(new Site(order));
    }

    private void stage(MinecraftServer server, ServerLevel level) {
        var orders = orders(server);
        if (!SMALL) {
            TwinStage.dig(level);
            TwinStage.clutter(level, SEED);
            TwinStage.supplies(level, true);
        }
        for (var order : orders) TwinStage.raise(level, order);
        TwinStage.snow(level, SEED);
        if (!SMALL) TwinStage.solvable(orders, TwinStage.raw(level, orders), true);
        var bodies = crew.stream().map(a -> body(server, a)).toList();
        TwinStage.gather(level, bodies, SEED);
        for (int i = 0; i < bodies.size(); i++) {
            var p = bodies.get(i);
            TwinStage.tools(p);
            if (!SMALL) continue;
            TwinStage.give(p, "cobblestone", 40);
            TwinStage.give(p, "sand", 16);
            TwinStage.give(p, "coal", 12);
            TwinStage.give(p, "spruce_log", 8);
            TwinStage.give(p, "dirt", 8);
        }
        audit(level, orders);
        audit.remember();
        for (var order : orders) TwinStage.receipt(archive(), order);
        for (var site : sites) site.stood = audit.standing(site.order);
        LOG.info("TWIN restart_stage case={} seed={} crew={} orders={}", CASE, SEED, crew.size(), sites.stream().map(s -> s.name() + " " + s.stood + "/" + s.order.targets()).toList());
        server.tickRateManager().setTickRate(RATE);
    }

    // ---- First start ----

    private boolean save(MinecraftServer server, ServerLevel level) {
        if (CRASH && ticks % LAG == 0) copy(server);
        if (CRASH && ticks % 10 == 0) forgotten(level);
        boolean late = ticks >= MOMENT;
        if (ticks % 10 != 0 && !late) return false;
        boolean fire = burning(level) > 0;
        // Both orders were taken up, and something new stands on the first and larger of them.
        boolean begun = sites.stream().noneMatch(s -> s.builds.isEmpty()) && sites.getFirst().finished < 0
                && sites.getFirst().stood >= 8 + (SMALL ? 0 : TwinPlans.LODGE_STANDING);
        if (!(begun && fire) && !late) return false;
        var steps = CRASH ? steps(level, audit.temporary()) : audit.temporary();
        if (steps.isEmpty() && !late) return false;
        // The power goes when the old receipts name every step, or nothing would show whether the second start takes them away.
        if (CRASH && !late && !steps(level, audit.forgotten(old)).isEmpty()) return false;
        String moment = "furnaces=" + burning(level) + " temporary=" + steps.size() + (late ? " late" : "");
        int snowed = snowfall(level);
        for (var problem : audit.receipts(server.getWorldPath(LevelResource.ROOT).resolve("olympus-schematics.json"), false))
            LOG.info("TWIN receipt_before_stop {}", problem);
        audit.save(BEFORE);
        var parts = new LinkedHashMap<String, Part>();
        for (var site : sites) {
            site.stood = audit.standing(site.order);
            parts.put(site.name(), site.part(ticks));
        }
        write(PAUSE, new Gson().toJson(new Pause(ticks, parts, steps.stream().map(p -> new int[]{p.getX(), p.getY(), p.getZ()}).toList(),
                System.currentTimeMillis(), audit.worth(), moment)));
        if (CRASH) Runtime.getRuntime().addShutdownHook(new Thread(() -> crash(server)));
        LOG.info("TWIN_SAVED case={} tick={} {} snowed={} parts={} steps={} ledger={}", CASE, ticks, moment, snowed, parts,
                steps.stream().limit(12).map(BlockPos::toShortString).toList(), audit.worth());
        return true;
    }

    /** Snow drifts through the openings: one or two layers on a few free cells of floor in every room of both houses. */
    private int snowfall(ServerLevel level) {
        int n = 0;
        for (var site : sites) if (site.finished < 0) {
            int fallen = 0, i = 0;
            for (var at : audit.rooms(site.order)) {
                var snow = Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, 1 + fallen % 2);
                if (fallen >= 4 || i++ % 3 != 0 || !level.getBlockState(at).isAir() || !snow.canSurvive(level, at)
                        || !level.getEntities(null, new net.minecraft.world.phys.AABB(at)).isEmpty()) continue;
                audit.fall(at, 1 + fallen++ % 2);
                n++;
            }
        }
        return n;
    }

    /** A temporary block that stood long enough before the last copy and is on no receipt of it is a fault of the builder. */
    private void forgotten(ServerLevel level) {
        var standing = steps(level, audit.temporary());
        laid.keySet().retainAll(standing);
        for (var pos : standing) laid.putIfAbsent(pos, ticks);
        for (var pos : steps(level, audit.forgotten(old))) TwinStage.check(laid.get(pos) > copied - WRITTEN,
                "The temporary block at " + pos.toShortString() + " stands since tick " + laid.get(pos) + " and is on no receipt of tick " + copied);
    }

    /** Without furnaces and tables, see {@link SiteAudit#workshop}. One of those that is left at the end counts in any case. */
    private static List<BlockPos> steps(ServerLevel level, List<BlockPos> temporary) {
        return temporary.stream().filter(pos -> !SiteAudit.workshop(level.getBlockState(pos))).toList();
    }

    private void copy(MinecraftServer server) {
        copied = ticks;
        try {
            Files.copy(server.getWorldPath(LevelResource.ROOT).resolve("olympus-schematics.json"), OLD, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            old = new Gson().fromJson(Files.readString(OLD), Receipts.class).sites();
        } catch (IOException missing) {
            LOG.info("TWIN no receipts to copy yet");
        }
    }

    /** After a power cut the receipts are as old as their last write. The world has its own saves and may be younger. */
    private static void crash(MinecraftServer server) {
        try {
            Files.copy(OLD, server.getWorldPath(LevelResource.ROOT).resolve("olympus-schematics.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    // ---- Second start ----

    private void reopen(MinecraftServer server, ServerLevel level) {
        pause = new Gson().fromJson(read(PAUSE), Pause.class);
        audit(level, orders(server));
        audit.restore(BEFORE);
        for (var step : pause.temporary()) carried.add(new BlockPos(step[0], step[1], step[2]));
        for (var site : sites) {
            site.stood = audit.standing(site.order);
            site.first = pause.parts().get(site.name());
            site.longest = site.first.longest();
            // A stretch without a new block goes on where it was. The time in between is nobody's.
            site.changed = -site.first.gap();
            // Done before the stop. Nobody resumes it, and it has to stand until the end all the same.
            if (site.first.finished() >= 0) site.finished = 0;
            // A stop may take the last click with it, but nothing that stood for longer.
            TwinStage.check(site.stood >= site.first.stood(), site.name() + " lost blocks over the restart: " + site.stood
                    + " of " + site.first.stood());
        }
        var known = new java.util.HashSet<BlockPos>();
        for (var receipt : archive().sites()) for (var p : receipt.temporary()) known.add(new BlockPos(p.get(0), p.get(1), p.get(2)));
        carried.retainAll(audit.temporary());
        if (CRASH) for (var step : carried) if (!known.contains(step)) knownOpen.add(step);
        if (!knownOpen.isEmpty()) LOG.info("TWIN_KNOWN_OPEN case={} laid less than {} ticks before the last receipt, nobody can know whose: {}", CASE, WRITTEN, knownOpen);
        downtime = System.currentTimeMillis() - pause.wall();
        LOG.info("TWIN_REOPENED case={} downtimeMs={} worked={} {} stood={} carried={} onReceipt={} furnaces={}", CASE,
                downtime, pause.ticks(), pause.moment(), sites.stream().map(s -> s.name() + " " + s.stood).toList(), carried.size(),
                carried.stream().filter(known::contains).count(), burning(level));
        for (var problem : audit.receipts(server.getWorldPath(LevelResource.ROOT).resolve("olympus-schematics.json"), false))
            LOG.info("TWIN receipt_after_start {}", problem);
        TwinStage.check(SiteAudit.jobs().isEmpty(), "Work began before anybody was there");
    }

    private boolean resumed(MinecraftServer server, ServerLevel level) {
        if (!counted && server.getPlayerList().getPlayerCount() == crew.size()) {
            counted = true;
            var now = audit.worth();
            LOG.info("TWIN_JOINED case={} tick={} stock={} atStop={}", CASE, ticks, now, pause.worth());
            // A few blocks may be mined or a tool worn out while the server goes down and comes up. Sand comes from beyond the counted field, four units for a block,
            // so one for each of three who dig there may come in between.
            double sand = now.get("sand") - pause.worth().get("sand");
            TwinStage.check(sand >= 0 && sand <= 12 && Math.abs(now.get("stone") - pause.worth().get("stone")) <= 8,
                    "The restart changed what the crew owns: " + now + " instead of " + pause.worth());
        }
        if (ticks % 100 == 0 && sites.stream().allMatch(s -> s.resumed >= 0 && s.finished < 0)) {
            var problems = audit.running(StockProbe.tasks().claims(), SiteAudit.jobs());
            TwinStage.check(problems.isEmpty(), "Running twice or not at all: " + problems);
        }
        boolean done = sites.stream().allMatch(s -> s.finished >= 0);
        if (done && settled < 0) settled = ticks;
        // A moment for the crews to walk off and for the receipts to reach the disk.
        if ((done || pause.ticks() + ticks < BUDGET) && (!done || ticks < settled + 100)) return false;
        var problems = audit.all(StockProbe.tasks().claims(), SiteAudit.jobs(), server.getWorldPath(LevelResource.ROOT).resolve("olympus-schematics.json"));
        var standing = audit.temporary();
        long leftFromBefore = carried.stream().filter(standing::contains).count();
        for (var site : sites) {
            var sum = site.part(ticks);
            boolean early = site.first.finished() >= 0;
            int worked = early ? site.first.finished() : pause.ticks() + (site.finished >= 0 ? site.finished : ticks);
            LOG.info("TWIN_RESULT case=restart scene={} seed={} stop={} site={} {} done={}/{} ticks={} firstBoot={} secondBoot={} atStop={} resumedAfter={}"
                            + " longestGap={} noClick={} cannotReach={} scaffoldUp={} scaffoldDown={} faces={} deaths={} walkPerBlock={} premature={}",
                    CASE, SEED, CRASH ? "crash" : "clean", site.name(), site.finished >= 0 ? "FINISHED" : "TIMED_OUT", audit.standing(site.order),
                    site.order.targets(), worked, Math.min(worked, pause.ticks()), Math.max(0, worked - pause.ticks()), site.first.stood(),
                    early ? "done" : site.resumed, site.longest, sum.noClick(), sum.cannotReach(), sum.up(), sum.down(), sum.faces(),
                    deaths(server), String.format(Locale.ROOT, "%.1f", sum.walk() / (double) Math.max(1, sum.paid())), SiteAudit.tally(site.premature));
        }
        LOG.info("TWIN_RESULT case=restart scene={} seed={} budget={} worked={} downtimeMs={} joiningTicks={} moment=\"{}\"", CASE, SEED, BUDGET,
                pause.ticks() + ticks, downtime, joining, pause.moment());
        // Nobody but its own crew may take a block out of an ordered house, finished or not.
        long open = audit.unguarded(StockProbe.tasks().claims());
        LOG.info("TWIN_RESULT case=restart scene={} seed={} audit={} carried={} leftFromBefore={} unguarded={}", CASE, SEED, SiteAudit.tally(problems),
                carried.size(), leftFromBefore, open);
        // A few of each kind and site, so that no kind hides another.
        for (var site : sites) for (var flaw : SiteAudit.Flaw.values()) {
            var here = problems.stream().filter(p -> p.flaw() == flaw && p.at() != null && audit.belongs(p.at(), site.order)).toList();
            if (!here.isEmpty()) LOG.info("TWIN_AUDIT site={} {}={} {}", site.name(), flaw, here.size(), here.stream().limit(12).toList());
        }
        for (var problem : problems) if (problem.at() == null) LOG.info("TWIN_AUDIT {}", problem);
        var bad = new ArrayList<String>();
        if (open > 0) bad.add(open + " blocks of the houses are anybody's to take");
        for (var site : sites) {
            if (site.finished < 0) bad.add(site.name() + " TIMED OUT at " + audit.standing(site.order) + "/" + site.order.targets());
            var early = site.premature.stream().filter(p -> p.at() == null || !knownOpen.contains(p.at())).toList();
            if (!early.isEmpty()) bad.add(site.name() + " was called finished with " + early);
        }
        // Holes where somebody took earth or rock are no part of the order, and neither is what lies beyond the yards. Printed only.
        var wrong = problems.stream().filter(p -> p.flaw() != SiteAudit.Flaw.GROUND && p.flaw() != SiteAudit.Flaw.STRAY
                && (SMALL || p.flaw() != SiteAudit.Flaw.LEDGER) && (p.at() == null || !knownOpen.contains(p.at()))).toList();
        if (!knownOpen.isEmpty()) LOG.info("TWIN_KNOWN_OPEN case={} still standing at the end: {}", CASE, knownOpen.stream().filter(standing::contains).toList());
        if (done && !wrong.isEmpty()) bad.add(wrong.toString());
        TwinStage.check(bad.isEmpty(), String.join("; ", bad));
        return true;
    }

    // ---- Both ----

    private void observe(ServerLevel level) {
        if (ticks % 20 == 0) audit.watch();
        for (var job : SiteAudit.jobs()) if (job instanceof SchematicBuild b) for (var site : sites)
            if (b.fingerprint().equals(site.order.fingerprint()) && b.corner().equals(site.order.origin()) && !site.builds.contains(b)) {
                site.builds.add(b);
                if (site.resumed < 0) site.resumed = ticks;
                LOG.info("TWIN resumed site={} tick={} status={}", site.name(), ticks, b.status());
            }
        for (var site : sites) {
            if (site.finished >= 0) continue;
            boolean says = !site.builds.isEmpty() && site.builds.getLast().built();
            if (ticks % 20 != 0 && !says) continue;
            int now = audit.standing(site.order);
            if (now != site.stood) site.changed = ticks;
            site.stood = now;
            site.longest = Math.max(site.longest, ticks - site.changed);
            if (!says) continue;
            // This is where a dashboard would turn green. Look at the blocks in the same tick.
            site.finished = ticks;
            site.premature = audit.finished(site.order, sites.stream().anyMatch(other -> other != site && other.finished < 0));
            LOG.info("TWIN finished site={} tick={} status={} premature={}", site.name(), ticks, site.builds.getLast().status(), site.premature);
        }
    }

    private void report() {
        for (var site : sites) if (site.finished < 0 && !site.builds.isEmpty()) {
            var build = site.builds.getLast();
            LOG.info("TWIN site={} tick={} stands={}/{} {} actions={}", site.name(), ticks, site.stood, site.order.targets(),
                    build.stats().line(build.corner()), ticks % 1000 == 0 ? build.actions() : "-");
        }
    }

    /** Lit furnaces on and round both sites, out of the block entities of 36 chunks. */
    private int burning(ServerLevel level) {
        int n = 0;
        for (int x = -20 >> 4; x <= 60 >> 4; x++) for (int z = -20 >> 4; z <= 60 >> 4; z++)
            for (var e : level.getChunk(x, z).getBlockEntities().values()) if (e.getBlockState().is(Blocks.FURNACE) && e.getBlockState().getValue(BlockStateProperties.LIT)) n++;
        return n;
    }

    private int deaths(MinecraftServer server) {
        return crew.stream().map(a -> server.getPlayerList().getPlayer(a.id())).filter(java.util.Objects::nonNull)
                .mapToInt(p -> p.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS))).sum();
    }

    private static EntityPlayerMPFake body(MinecraftServer server, Agent agent) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id());
    }

    private static SchematicArchive archive() {
        try {
            var field = Olympus.class.getDeclaredField("manager");
            field.setAccessible(true);
            var method = AgentManager.class.getDeclaredMethod("schematicArchive");
            method.setAccessible(true);
            return (SchematicArchive) method.invoke(field.get(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }

    private static void write(Path file, String text) {
        try {
            Files.writeString(file, text);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }
}
