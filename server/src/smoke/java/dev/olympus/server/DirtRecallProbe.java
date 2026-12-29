package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;

import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Pay for a grade cell, then check which demand controls the next expedition. */
public final class DirtRecallProbe implements SiteLab {
    private static final Agent FIRST = new Agent("Atlas", "Atlas");
    private static final List<Agent> CREW = List.of(FIRST, new Agent("Hermes", "Hermes"), new Agent("Apollo", "Apollo"));
    private static final BlockPos ORIGIN = new BlockPos(224, SiteStage.FLOOR, 224);
    private static final String LOG = "spruce_log";
    private final UUID id = UUID.randomUUID();
    private final Skill[] workers = new Skill[3];
    private Tasks tasks;
    private SchematicArchive archive;
    private SchematicBuild site;
    private Map<String, Integer> remaining;
    private BitSet paid, done;
    private Object placement;
    private MaterialTrip trip;
    private BlockPos from, atPayment;
    private int ticks, staged, loading, picked, clicked, launched, settled, checkpoint, paidTicks, grader, other;
    private String stopped;

    @Override public int limit() { return 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            check(server.overworld().getSeed() == 20261217L, "Use a fresh disposable SiteLab");
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(100);
            for (var agent : CREW) command.accept("spawn " + agent.alias());
            return false;
        }
        if (site == null) {
            check(ticks < 500, "Setup miss: waiting for residents");
            if (SiteStage.here(server, CREW)) stage(server, command);
            return false;
        }
        var p = player(server, FIRST);
        if (workers[0] == null) {
            if (ticks - staged < 30 || !SiteStage.here(server, CREW)) return false;
            start(server, 0);
            return false;
        }
        try {
            check(p != null && p.isAlive() && Survival.allowed(FIRST, p) && p.getHealth() == p.getMaxHealth()
                    && p.getFoodData().getFoodLevel() >= 12 && tasks.current(FIRST, id) && tasks.assigned(FIRST, workers[0])
                    && site.active(), "Lost healthy original assignment");
            check(ticks < 5_800, "Timed out");
            check(remaining.get(LOG) == 45 && CREW.stream().map(a -> player(server, a)).allMatch(body ->
                    body != null && body.isAlive() && body.getInventory().countItem(Items.SPRUCE_LOG) == 0),
                    "Lost a peer or changed wood supply");
            if (trip == null) prepare(server, p);
            else if (follow(server, p)) {
                for (var a : CREW) tasks.cancel(a, player(server, a));
                tasks.claims().releaseYard(site);
                archive.close();
                return true;
            }
            return false;
        } catch (AssertionError error) {
            throw new AssertionError((settled == 0 ? "Setup miss" : "After peer payment") + " at " + ticks
                    + " " + error.getMessage() + " load/pickup/launch/final=" + loading + "/" + picked + "/" + launched
                    + "/" + settled + " due=" + remaining + " end=" + stopped + " actions=" + site.actions(), error);
        }
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        tasks = StockProbe.tasks();
        check(tasks.claims().sites().isEmpty(), "Expected an unused site");
        // Two plain dirt cells one course below the floor. The 15 three-log posts are unfunded.
        var cells = new short[9 * 7 * 3];
        cells[9] = cells[17] = 1;
        for (int y = 0; y < 3; y++) for (int z = 4; z < 7; z++) for (int x = 2; x <= 6; x++)
            cells[(y * 7 + z) * 9 + x] = 2;
        var model = new SchematicFile.Model("schem", 9, 3, 7, List.of("minecraft:air", "minecraft:dirt",
                "minecraft:spruce_log[axis=y]"), cells, 47, 0, 0, 0, 1).withSections(null, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-DirtRecall.schem", model, recipes, Map.of());
        check(plan.targets.size() == 47 && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Bad plan");
        var starts = List.of(ORIGIN, ORIGIN.offset(148, 0, 1), ORIGIN.offset(4, 0, -204));
        for (int i = 0; i < CREW.size(); i++) {
            var a = CREW.get(i);
            command.accept("mode " + a.alias() + " manual");
            var p = player(server, a);
            check(!tasks.busy(a) && p.getInventory().isEmpty(), "Unexpected resident stock or work");
            SiteStage.put(p, starts.get(i));
            SiteStage.kit(p, i == 0 ? Map.of("iron_shovel", 1, "iron_axe", 1) : Map.of("dirt", 1));
        }
        archive = new SchematicArchive(Path.of("dirt-recall.json"));
        site = new SchematicBuild(plan, ORIGIN, CREW, tasks, archive, recipes, null);
        SiteStage.looked(site, "spruce_log");
        tasks.claims().reserveYard(site, site.area());
        remaining = field(SchematicBuild.class, site, "remaining");
        paid = field(SchematicBuild.class, site, "paidHere");
        done = field(SchematicBuild.class, site, "done");
        grader = plan.targets.indexOf(plan.targets.stream().filter(t -> t.cell() == 9).findFirst().orElseThrow());
        other = plan.targets.indexOf(plan.targets.stream().filter(t -> t.cell() == 17).findFirst().orElseThrow());
        check(remaining.get("dirt") == 2 && remaining.get(LOG) == 45, "Bad bill " + remaining);
        staged = ticks;
    }

    private void start(MinecraftServer server, int index) {
        var a = CREW.get(index);
        check(!tasks.busy(a), "Unexpected assignment for " + a);
        workers[index] = site.member(a);
        tasks.start(a, player(server, a), index == 0 ? id : UUID.randomUUID(), workers[index], result -> {
            stopped = result.detail();
            site.finished(result);
        });
    }

    private void prepare(MinecraftServer server, EntityPlayerMPFake p) {
        var worker = workers[0];
        Skill child = field(worker.getClass(), worker, "child");
        Object job = field(worker.getClass(), worker, "job");
        if (child instanceof EarthLoad && loading == 0) {
            check(job != null && (int) field(job.getClass(), job, "target") == grader
                    && "dirt".equals(field(worker.getClass(), worker, "sourcing"))
                    && p.getInventory().countItem(Items.DIRT) == 0, "Expected empty grade fetch");
            placement = job;
            loading = ticks;
        }
        if (loading > 0 && picked == 0 && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIRT) > 0) {
            check(p.getInventory().countItem(Items.DIRT) > 0 && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.GRASS_BLOCK)
                    + p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT) > 0, "Unpaid soil");
            picked = ticks;
        }
        // Stagger ordinary crew starts. Both peers must walk in from their original positions.
        if (picked > 0 && workers[1] == null && !(child instanceof EarthLoad)) {
            start(server, 1);
            start(server, 2);
            Olympus.LOG.info("LAB_PROGRESS dirtRecall load={} picked={} peersStarted={} feet={} dirt={}",
                    loading, picked, ticks, p.blockPosition(), p.getInventory().countItem(Items.DIRT));
        }
        if (!done.get(grader)) {
            check(loading == 0 || job == placement, "Lost original grade job");
            check(!(child instanceof MaterialTrip), "Departed before grading");
            if (paid.get(grader) && clicked == 0) {
                check(picked > loading && used(p) == 1 && remaining.get("dirt") == 2
                        && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIRT) == p.getInventory().countItem(Items.DIRT) + 1,
                        "Missing dirt debit before confirmation");
                clicked = ticks;
            }
            return;
        }
        // The click and its receipt can fall into one tick.
        if (clicked == 0 && paid.get(grader)) clicked = ticks;
        trip = field(worker.getClass(), worker, "expedition");
        // Whoever has dirt left in the pack lays the second cell on the way, and nobody has to come for it.
        if (trip == null && remaining.get("dirt") <= 1) {
            check(ticks - clicked < 400, "Neither the second cell nor the wide spruce trip after the first one");
            return;
        }
        boolean both = remaining.get("dirt") == 0;
        check(clicked > picked && paid.get(grader) && used(p) == (both ? 2 : 1) && remaining.get("dirt") == (both ? 0 : 1)
                && paid.get(other) == both && server.overworld().getBlockState(ORIGIN.south()).is(Blocks.DIRT),
                "Missing first paid placement");
        check(job == null && trip != null && child == trip && LOG.equals(trip.item())
                && (boolean) field(MaterialTrip.class, trip, "wide") && (int) field(MaterialTrip.class, trip, "due") == 45,
                "Confirmation did not dispatch the wide spruce trip in the same shift");
        launched = ticks;
        from = p.blockPosition().immutable();
        String key = field(worker.getClass(), worker, "sourcing");
        Olympus.LOG.info("LAB_PROGRESS dirtRecall clicked={} confirmedAndLaunched={} from={} source={} due={}",
                clicked, launched, from, key, remaining);
    }

    private boolean follow(MinecraftServer server, EntityPlayerMPFake p) {
        var worker = workers[0];
        check(field(worker.getClass(), worker, "child") == trip && field(worker.getClass(), worker, "expedition") == trip
                && field(worker.getClass(), worker, "job") == null, "Replaced expedition or claimed a placement");
        boolean recalled = field(MaterialTrip.class, trip, "recalled");
        int age = field(MaterialTrip.class, trip, "ticks");
        var feet = p.blockPosition();
        if (settled == 0 && used(p) == 2) {
            check(done.get(other) && site.verified() == 2 && !recalled && !trip.homebound(), "Turned back before it was away");
            if (site.away(feet) <= 16 || trip.farthest() < 24) return false;
            settled = ticks;
            atPayment = feet.immutable();
            paidTicks = age;
        }
        if (settled == 0 && remaining.get("dirt") == 0) {
            check(done.get(other) && paid.get(other) && used(p) == 1 && site.verified() == 2
                    && server.overworld().getBlockState(ORIGIN.offset(8, 0, 1)).is(Blocks.DIRT), "No final dirt receipt");
            int peer = used(player(server, CREW.get(1))) == 1 ? 1 : 2;
            var payer = player(server, CREW.get(peer));
            check(used(payer) == 1 && payer.getInventory().countItem(Items.DIRT) == 0
                    && used(player(server, CREW.get(3 - peer))) == 0
                    && (int) field(workers[peer].getClass(), workers[peer], "contributions") == 1,
                    "Could not attribute the second placement");
            check(site.away(feet) > 16 && trip.farthest() >= 24, "Final dirt placed before departure");
            settled = ticks;
            atPayment = feet.immutable();
            paidTicks = age;
            Olympus.LOG.info("LAB_PROGRESS dirtRecall peer={} settled={} scout={} tripTicks={} recalled={} logsDue={}",
                    CREW.get(peer).alias(), settled, feet, age, recalled, remaining.get(LOG));
        }
        check(!recalled && !trip.homebound(), "Unexpected turn recalled=" + recalled + " trip=" + trip.detail());
        if (settled == 0) return false;
        check(remaining.get("dirt") == 0 && site.verified() == 2, "Grade reopened");
        Object step = field(MaterialTrip.class, trip, "step");
        if (age <= paidTicks || !p.onGround() || p.isInLiquid()
                || !(field(MaterialTrip.class, trip, "child") instanceof Walk) || !"OUT".equals(String.valueOf(step)))
            return false;
        if (checkpoint == 0) checkpoint = ticks;
        double before = range(atPayment), now = range(feet);
        if (ticks == checkpoint || now < before + 16) return false;
        Olympus.LOG.info("LAB_RESULT dirtRecall paid=2 launch={} final={} checkpoint={} age={} range={}→{} logsDue={} recalled=false",
                launched, settled, checkpoint, ticks, before, now, remaining.get(LOG));
        return true;
    }

    private double range(BlockPos feet) {
        return Math.hypot(feet.getX() - from.getX(), feet.getZ() - from.getZ());
    }

    private static int used(EntityPlayerMPFake p) {
        return p.getStats().getValue(Stats.ITEM_USED, Items.DIRT);
    }
}
