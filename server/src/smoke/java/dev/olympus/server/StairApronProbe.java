package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** A low buyer, a real carrier still far away and no local raw stone. Only the buyer's health changes. */
public final class StairApronProbe implements SiteLab {
    private static final Agent BUYER = new Agent("Atlas", "Atlas"), FAR = new Agent("Hermes", "Hermes");
    private static final List<Agent> CREW = List.of(BUYER, FAR);
    private static final String STAIR = "cobbled_deepslate_stairs";
    private static final int WIDTH = 37, LENGTH = 29, GRADE = 13, DUE = 19;
    private static final BlockPos ORIGIN = new BlockPos(200, SiteStage.FLOOR, 192);
    private static final BlockPos START = ORIGIN.offset(25, 2, 28), APRON = ORIGIN.offset(25, 1, 33);
    private final boolean healthy = switch (System.getProperty("olympus.test.labCase", "injured")) {
        case "injured" -> false;
        case "healthy" -> true;
        default -> throw new IllegalArgumentException("Choose injured or healthy");
    };
    private Tasks tasks;
    private SchematicBuild site;
    private SchematicArchive archive;
    private Skill worker, carrier, route;
    private Quarry quarry;
    private BlockPos goal;
    private int tick, staged, start, turn, depart, landed, failedBefore, released, shunUntil;
    /** Whether the healthy buyer set out for the field straight from the yard. */
    private boolean direct;
    private int waits, stale, accurate, searched;

    @Override public int limit() { return 1800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++tick == 1) {
            for (var a : CREW) command.accept("spawn " + a.alias());
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, CREW)) return false;
            for (var a : CREW) {
                command.accept("mode " + a.alias() + " manual");
                command.accept("combat " + a.alias() + " false");
            }
            server.tickRateManager().setTickRate(100);
            stage(server);
            staged = tick;
            return false;
        }
        if (tick - staged < 35) return false;
        var p = player(server, BUYER);
        var far = player(server, FAR);
        if (start == 0) {
            check(START.equals(p.blockPosition()) && p.onGround() && Farm.ready(p)
                    && p.getHealth() == (healthy ? 20 : 8) && p.getFoodData().getFoodLevel() == 16
                    && SchematicSupply.fieldReady(p) == healthy && new Quarry(tasks.claims(), 30, true).supplied(p, 30)
                    && tasks.claims().inYard(START) && tasks.claims().inYard(APRON.north()) && !tasks.claims().inYard(APRON)
                    && Protection.permits(p, START) && Protection.permits(p, APRON)
                    && tasks.storage().entries().isEmpty() && site.due().equals(Map.of(STAIR, DUE)), "Invalid buyer setup");
            carrier = begin(FAR, far);
            worker = begin(BUYER, p);
            start = tick;
            return false;
        }
        int age = tick - start;
        int away = site.away(far.blockPosition());
        check(tasks.assigned(BUYER, worker) && tasks.assigned(FAR, carrier) && away > CrewStock.NEAR
                && far.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == 20, "Lost buyer or remote stock " + site.actions());
        check(p.isAlive() && p.getHealth() == (healthy ? 20 : 8) && p.getInventory().countItem(Items.WOODEN_PICKAXE) == 1
                && p.getInventory().countItem(Items.COBBLED_DEEPSLATE) == 0 && p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS) == 0
                && site.stats().paid() == 0 && site.verified() == 0, "Changed health, stock or receipt");
        int now = read("lastTurn");
        if (now != turn) {
            turn = now;
            observe(p, age);
        }
        if (age < 1050 && (healthy ? searched == 0 : landed == 0 || age - landed < 440)) return false;
        trace("result", p, age);
        Olympus.LOG.info("LAB_RESULT stair-apron healthy={} away={} exit={} landed={} released={} shunUntil={} search={} waits={} stale={} accurate={}",
                healthy, away, depart, landed, released, shunUntil, searched, waits, stale, accurate);
        if (!direct) {
            check(depart > 0, "No stair exit dispatched " + site.actions());
            check(landed > depart, "Blocked exit to " + goal);
        }
        if (healthy) check(searched > landed, "Reached apron but never started deepslate search");
        else {
            check(released > landed && shunUntil > 0 && waits >= 40, "No released, shunned stair claim with idle turns");
            check(stale == 0 && accurate > 0, "Unexplained idle buyer after arrival " + site.actions());
        }
        site.pause();
        tasks.cancel(BUYER, p);
        tasks.cancel(FAR, far);
        archive.close();
        return true;
    }

    private void observe(EntityPlayerMPFake p, int age) {
        Skill child = read("child");
        Object job = read("job");
        String reason = read("reason");
        Map<String, Integer> shunned = read("shunned");
        int until = shunned.getOrDefault(STAIR, 0);
        if (route == null && child != null && child.getClass().getSimpleName().equals("Follow")
                && job != null && STAIR.equals(field(job.getClass(), job, "item"))) {
            List<SchematicRoute.Step> steps = field(child.getClass(), child, "steps");
            var end = steps.getLast().feet();
            goal = new BlockPos(end.x(), end.y(), end.z());
            trace("exit", p, age);
            check(depart == 0 && tasks.claims().inYard(p.blockPosition()) && !tasks.claims().inYard(goal)
                    && goal.getY() == APRON.getY() && goal.getZ() == APRON.getZ(), "Repeated or misdirected stair exit");
            depart = age;
            failedBefore = read("walkFailures");
            route = child;
        }
        if (route != null && child != route) {
            trace("follow-end", p, age);
            check((int) read("walkFailures") == failedBefore && goal.equals(p.blockPosition()) && p.onGround(),
                    "Blocked route to " + goal + " " + route.detail());
            landed = age;
            route = null;
        }
        Skill step = child instanceof SiteErrand ? field(SiteErrand.class, child, "child") : child;
        if (step instanceof SlateTrip) {
            // A healthy buyer may set out at once, without a look at the apron for stairs that are far away. A hurt one never.
            direct |= healthy && depart == 0;
            check(healthy && (landed > 0 || direct), "Unsafe or premature field dispatch");
            Skill work = field(SlateTrip.class, step, "child");
            if (work instanceof Quarry q && q.slate()) quarry = q;
        }
        // A search can exhaust in a single tick. Keep its identity even if SlateTrip has since released it.
        if (quarry != null && field(Quarry.class, quarry, "origin") != null) {
            trace("searched", p, age);
            check(SchematicSupply.fieldReady(p), "Buyer lost field eligibility during search");
            searched = age;
        }
        if (age % 200 == 0) trace("watch", p, age);
        // A hurt buyer may also give up the stairs at once and wait where it stands: there is nothing to fetch from the apron.
        direct |= !healthy && depart == 0 && child == null && job == null && until > turn;
        if (landed == 0 && !direct || healthy || child != null || job != null || until <= turn) return;
        if (released == 0) {
            released = age;
            shunUntil = until;
            trace("released", p, age);
            BitSet busy = field(SchematicBuild.class, site, "busy");
            check(busy.isEmpty() && !SchematicSupply.fieldReady(p), "Stair still claimed or buyer field-ready");
        }
        // Ignore the end of Follow and normal settling. Count only real idle worker turns during the personal miss.
        if (age - released < 20) return;
        waits++;
        if (reason.startsWith("climbing down to fetch ")) stale++;
        else if (reason.contains("health") || reason.contains("recover")
                || (reason.contains("deepslate") || reason.contains("stairs"))
                && (reason.contains("wait") || reason.contains("retry") || reason.contains("cannot"))) accurate++;
        if (waits == 1) trace("waiting", p, age);
    }

    private <T> T read(String key) { return field(worker.getClass(), worker, key); }

    private void trace(String event, EntityPlayerMPFake p, int age) {
        Skill child = read("child");
        Olympus.LOG.info("STAIR_APRON event={} age={} turn={} hp={} food={} at={} goal={} job={} child={} shun={} settle={} detail={}",
                event, age, turn, p.getHealth(), p.getFoodData().getFoodLevel(), p.blockPosition(), goal, read("job"),
                child == null ? "-" : child.getClass().getSimpleName(), read("shunned"), read("settle"), worker.detail());
    }

    private Skill begin(Agent agent, EntityPlayerMPFake player) {
        var skill = site.member(agent);
        tasks.start(agent, player, UUID.randomUUID(), skill, site::finished);
        return skill;
    }

    /** Only the dry south edge is staged. The row at the base has real support and the apron drops one step. */
    private void stage(MinecraftServer server) {
        tasks = StockProbe.tasks();
        var level = server.overworld();
        for (int x = 9; x < 9 + DUE; x++) {
            level.setBlock(ORIGIN.offset(x, -1, 26), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            for (int z = 27; z <= 35; z++) {
                level.setBlock(ORIGIN.offset(x, 0, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
                if (z == 28) level.setBlock(ORIGIN.offset(x, 1, z), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            }
        }
        var cells = new short[WIDTH * LENGTH * (GRADE + 1)];
        Arrays.fill(cells, (short) -1);
        int row = 26 * WIDTH + 9;
        Arrays.fill(cells, row, row + DUE, (short) 0);
        var model = new SchematicFile.Model("schem", WIDTH, GRADE + 1, LENGTH,
                List.of("minecraft:" + STAIR + "[facing=south,half=bottom,shape=straight,waterlogged=false]"),
                cells, DUE, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1, null, GRADE);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-Stair-Apron.schem", model, recipes, Map.of());
        check(plan.targets.size() == DUE && plan.report.unsupported() == 0 && plan.report.impossible() == 0, "Unsupported row");
        archive = new SchematicArchive(Path.of("stair-apron.json"));
        site = new SchematicBuild(plan, ORIGIN, CREW, tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        var far = player(server, FAR);
        // Somebody who runs all the way must not be near before the buyer is through.
        SiteStage.put(far, ORIGIN.north(700));
        SiteStage.kit(far, Map.of(STAIR, 20));
        var p = player(server, BUYER);
        SiteStage.put(p, START);
        SiteStage.kit(p, Map.of("wooden_pickaxe", 1));
        p.setHealth(healthy ? 20 : 8);
        p.getFoodData().setFoodLevel(16);
        p.getFoodData().setSaturation(0);
    }
}
