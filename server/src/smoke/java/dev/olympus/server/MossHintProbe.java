package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Two independent site errands. A third resident can see a single carpet, with no moss to harvest. */
public final class MossHintProbe implements SiteLab {
    private static final String MOSS = "moss_block", WALL = "mossy_cobblestone";
    private static final BlockPos SITE = new BlockPos(160, SiteStage.FLOOR, 232), HINT = SITE.offset(100, 0, -128);
    private static final Agent WITNESS = new Agent("Demeter", "Demeter");
    private final Scout east = new Scout(new Agent("Atlas", "Atlas"), SITE.east(3).north(7), 17);
    private final Scout west = new Scout(new Agent("Athena", "Athena"), SITE.west(7).south(3), 16);
    private final List<Agent> residents = List.of(east.agent, west.agent, WITNESS);
    private Tasks tasks;
    private SchematicBuild site;
    private int settle, age, concurrent, together, missed;

    @Override public int limit() { return 4200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            check(server.overworld().getSeed() == 20261217L, "Expected disposable flat SiteLab");
            tasks = StockProbe.tasks();
            residents.forEach(a -> command.accept("spawn " + a.alias()));
            return false;
        }
        if (site != null) return observe(server);
        if (!SiteStage.here(server, residents)) return false;
        var witness = player(server, WITNESS);
        if (++settle == 1) {
            for (var a : residents) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            for (var scout : List.of(east, west)) {
                SiteStage.put(player(server, scout.agent), scout.start);
                SiteStage.kit(player(server, scout.agent), Map.of("cobblestone", scout.stone));
            }
            SiteStage.put(witness, HINT.east(6));
            SiteStage.kit(witness, Map.of());
            var level = server.overworld();
            level.getChunkAt(HINT);
            check(level.isEmptyBlock(HINT) && level.getBlockState(HINT.below()).is(Blocks.GRASS_BLOCK)
                    && level.setBlockAndUpdate(HINT, Blocks.MOSS_CARPET.defaultBlockState()), "Invalid carpet setup");
            return false;
        }
        if (settle < 120 || settle % 20 != 0) return false;
        // Wait for normal background rays and discovery. No writes to the map or trip.
        var report = report(server);
        var recipes = SchematicRecipes.capture(server);
        var routes = tasks.routes(recipes);
        if (report == null || !routes.source(MOSS)) {
            check(settle < 900, "No witnessed and unlocked moss hint, report=" + report + " source=" + routes.source(MOSS));
            return false;
        }
        var claims = tasks.claims();
        check(matches(report) && Sight.hits(Sight.ray(witness, Vec3.atBottomCenterOf(HINT).add(0, .03, 0)), HINT)
                && Protection.permits(witness, HINT) && tasks.activeCount() == 0 && tasks.storage().entries().isEmpty()
                && claims.sites().isEmpty(), "Unexpected sight or active work " + report);
        var blocks = new HashMap<BlockPos, String>();
        for (int i = 0; i < 33; i++) blocks.put(new BlockPos(i % 4, i / 16, i / 4 % 4), "minecraft:" + WALL);
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("MossHint", 4, 3, 4, blocks));
        site = new SchematicBuild(plan, SITE, List.of(east.agent, west.agent), tasks,
                new SchematicArchive(Path.of("moss-hint.json")), recipes, null);
        claims.reserveYard(site, site.area());
        check(!claims.inYard(HINT) && !claims.nearSettlement(HINT) && !claims.building(HINT)
                && SchematicMaterials.plan(site.due(), Map.of("cobblestone", 33), routes).gather().equals(Map.of(MOSS, 33)),
                "Invalid report access or price " + site.due());
        // Survey a real open wall cell, as in BulkMossProbe. Both workers still choose their own jobs.
        var p = player(server, east.agent);
        try {
            var pump = SchematicBuild.class.getDeclaredMethod("pump", EntityPlayerMPFake.class);
            pump.setAccessible(true);
            pump.invoke(site, p);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot survey the site", e);
        }
        SchematicSight view = field(SchematicBuild.class, site, "sight");
        view.glance(p, SITE.east(3));
        check(view.known(SITE.east(3)) && site.verified() == 0, "No open wall observed");
        Olympus.LOG.info("LAB_HINT_START witness={} report={} due={}", witness.position(), report, site.due());
        for (var scout : List.of(east, west)) {
            var worker = player(server, scout.agent);
            check(worker.blockPosition().equals(scout.start) && SchematicSupply.fieldReady(worker)
                    && report.distance(worker.getBlockX(), worker.getBlockZ()) > Sight.VIEW
                    && SchematicSupply.held(worker).equals(Map.of("cobblestone", scout.stone)), "Bad start " + scout.agent);
            scout.job = site.member(scout.agent);
            tasks.start(scout.agent, worker, UUID.randomUUID(), scout.job, site::finished);
        }
        return false;
    }

    private ForageMap.Patch report(MinecraftServer server) {
        return tasks.claims().vision.forage.lead(MOSS, SITE.getX(), SITE.getZ(), SITE.getX(), SITE.getZ(),
                MaterialTrip.KNOWN, server.getTickCount());
    }

    private static boolean matches(ForageMap.Patch patch) {
        return patch.item().equals("moss_carpet") && HINT.equals(new BlockPos(patch.x(), patch.y(), patch.z()));
    }

    private final class Scout {
        final Agent agent;
        final BlockPos start;
        final int stone;
        Skill job;
        MaterialTrip trip;
        ForageMap.Patch previous;
        BlockPos leg;
        boolean guided;
        int selected, checked, laterLegs;
        double range, change, shared, after;

        Scout(Agent agent, BlockPos start, int stone) {
            this.agent = agent;
            this.start = start;
            this.stone = stone;
        }

        void sample(MinecraftServer server) {
            var p = player(server, agent);
            check(p != null && p.isAlive() && Survival.allowed(agent, p) && tasks.assigned(agent, job), "Lost worker " + agent);
            check(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK) == 0
                    && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK) == 0
                    && p.getInventory().countItem(Items.MOSS_BLOCK) == 0, "Unexpected moss payment " + agent);
            Skill action = field(job.getClass(), job, "child");
            if (!(action instanceof SiteErrand request) || !request.load().item().equals(MOSS)) {
                check(trip == null, "Lost moss request " + agent + " " + job.detail());
                return;
            }
            Skill child = field(SiteErrand.class, request, "child");
            if (trip == null && child instanceof MaterialTrip run) {
                trip = run;
                var load = request.load();
                check(load.work() == SupplyPlan.Work.GATHER && load.quick() && MOSS.equals(run.item())
                        && (int) field(MaterialTrip.class, run, "due") == load.count(), "Unexpected dispatch " + load);
                Olympus.LOG.info("LAB_HINT_REQUEST tick={} worker={} feet={} heading={} load={}",
                        age, agent.alias(), p.position(), run.heading(), load);
            }
            if (trip == null) return;
            check(child == trip && !trip.homebound(), "Search ended early " + agent + " " + job.detail());
            ForageMap.Patch lead = field(MaterialTrip.class, trip, "lead");
            boolean walking = lead != null && field(MaterialTrip.class, trip, "child") instanceof Walk;
            double distance = Math.hypot(p.getX() - HINT.getX() - .5, p.getZ() - HINT.getZ() - .5);
            // Count movement only between consecutive samples of a real guided walk.
            change = guided && walking ? range - distance : 0;
            range = distance;
            guided = walking;
            if (lead != null) {
                check(matches(lead), "Different report " + lead);
                if (selected == 0) {
                    selected = age;
                    Olympus.LOG.info("LAB_HINT_LEAD tick={} worker={} feet={} range={} report={}", age, agent.alias(), p.position(), range, lead);
                    check(range > Sight.VIEW, "First report was local for " + agent);
                }
                BlockPos goal = field(MaterialTrip.class, trip, "leg");
                if (walking && goal != null && goal != leg) {
                    leg = goal;
                    if (missed > 0) laterLegs++;
                }
            } else if (previous != null) {
                double last = field(MaterialTrip.class, trip, "lastRange");
                Olympus.LOG.info("LAB_HINT_RELEASE tick={} worker={} feet={} lastRange={} fresh={} shared={} after={}",
                        age, agent.alias(), p.position(), last, report(server), shared, after);
                if (last <= 3.5 && range < 5 && report(server) == null) checked = age;
            }
            previous = lead;
        }
    }

    private boolean observe(MinecraftServer server) {
        age++;
        boolean paired = east.guided && west.guided;
        east.sample(server);
        west.sample(server);
        check(site.due().equals(Map.of(WALL, 33)) && site.verified() == 0 && site.stats().paid() == 0, "Unearned masonry");
        if (east.trip != null && west.trip != null) concurrent++;
        if (paired && east.guided && west.guided) {
            together++;
            east.shared += east.change;
            west.shared += west.change;
        }
        if (missed != 0) {
            east.after += east.change;
            west.after += west.change;
        } else if (east.checked > 0 || west.checked > 0) {
            missed = age;
            Olympus.LOG.info("LAB_HINT_MISS tick={} ranges={},{} held={},{} concurrent={} sharedTicks={}",
                    age, east.range, west.range, east.previous, west.previous, concurrent, together);
            check(concurrent > 0, "First carpet check preceded the second search");
        }
        check(age < 3000 && (concurrent > 0 || age < 650), "Inconclusive hint search " + site.actions()
                + " selected=" + east.selected + "/" + west.selected + " ranges=" + east.range + "/" + west.range);
        if (missed == 0 || age < missed + 140) return false;
        Olympus.LOG.info("LAB_HINT_RESULT tick={} concurrent={} selected={},{} guidedTicks={} shared={},{} checked={},{} "
                        + "afterMiss={},{} laterLegs={},{} fresh={} picked=0 due={}", age, concurrent, east.selected, west.selected,
                together, east.shared, west.shared, east.checked, west.checked, east.after, west.after, east.laterLegs,
                west.laterLegs, report(server), site.due());
        check(concurrent > 0 && report(server) == null, "Missing concurrent searches or shared miss");
        check(Math.min(east.shared, west.shared) < 26, "Both scouts walked a full leg toward one unconfirmed carpet");
        return true;
    }
}
