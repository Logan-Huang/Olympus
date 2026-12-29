package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable post-expedition snapshot. The scout already owns the cargo. No timber trip or receipt is seeded. */
public final class ScoutRejoinProbe implements SiteLab {
    private static final Agent BUILDER = new Agent("Atlas", "Atlas"), SCOUT = new Agent("bot19", "bot19");
    private static final BlockPos SITE = new BlockPos(96, 85, 96);
    private static final int GATE = 104, START = 250, WALL = 9,
            RAIL = 9; // Nothing in the pack can be laid. Out of sand somebody shut in builds a step for itself.
    private static final Map<String, Integer> PACK = Map.of("clay_ball", 16);
    private final int food = switch (System.getProperty("olympus.test.labCase", "hungry")) {
        case "hungry" -> 12;
        case "fed" -> 16;
        default -> throw new IllegalArgumentException("Expected hungry or fed");
    };
    private AgentManager manager;
    private Tasks tasks;
    private Method deliver, recruit, supply;
    private EntityPlayerMPFake scout;
    private SchematicBuild site;
    private SchematicArchive archive;
    private UUID original, hunt, rejoined;
    private Skill approach;
    private Vec3 previous;
    private int column = -12, staged, started, attempts, failed, window, offer;
    private boolean hunting, huntingAtWindow, crossed;

    @Override public int limit() { return 32_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        try {
            int now = server.getTickCount();
            if (manager == null) {
                manager = field(Olympus.class, null, "manager");
                var level = server.overworld();
                check(level.getSeed() == 20261217L && level.getOverworldClockTime() % 24000 < 12000, "Expected daylight SiteLab");
                level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
                level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
                server.tickRateManager().setTickRate(120);
                for (var a : List.of(BUILDER, SCOUT)) {
                    command.accept("spawn " + a.alias());
                    command.accept("mode " + a.alias() + " manual");
                }
                return false;
            }
            if (column <= START + 10) {
                for (int i = 0; i < 8 && column <= START + 10; i++) lane(server.overworld(), column++);
                return false;
            }
            if (site == null) {
                if (SiteStage.here(server, List.of(BUILDER, SCOUT))) stage(server, now);
                return false;
            }
            if (now < staged + 12) return false;
            verify(now);
            if (original == null) {
                if (now - staged > 280) throw blocked("No surveyed clay offer", now);
                SchematicSight sight = field(SchematicBuild.class, site, "sight");
                if (sight == null || !sight.known(SITE) || site.need().inputs().clay() != 16) return false;
                check(scout.onGround() && scout.blockPosition().distSqr(feet(START, 0)) <= 4
                        && MealRequests.needs(scout) == (food == 12) && FoodTrip.canDepart(scout), "Wrong scout start");
                dispatch(now);
                if (!site.volunteers(SCOUT)) throw blocked("Missing initial volunteer", now);
                original = jobId();
                started = now;
                stock(now, true, false);
                Olympus.LOG.info("LAB_REJOIN start={} job={} food={} hp={} feet={} clayDue=16 pack={}",
                        now, original, food, scout.getHealth(), scout.blockPosition(), PACK);
                return false;
            }
            if (failed == 0) {
                if (tasks.current(SCOUT, original)) observeApproach(now);
                else openGate(server.overworld(), now);
            }
            if (hunting && !tasks.current(SCOUT, hunt)) {
                hunting = false;
                Olympus.LOG.info("LAB_REJOIN huntEnded={} job={} feet={} result={}", now, hunt, scout.blockPosition(), tasks.report(SCOUT));
            }
            if (now % 10 == 0) dispatch(now);
            if (failed == 0) return false;
            return observeReturn(now);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // A homeless FoodTrip cannot depart from SiteLab's underground flat floor. Use an open-air
    // causeway with high rails, a closed crosswall and nine single rises on the site side.
    private static BlockPos feet(int x, int z) {
        return SITE.offset(x, -Math.clamp((x - 12) / 3, 0, 9), z);
    }

    private static void lane(ServerLevel level, int x) {
        for (int z = -WALL; z <= WALL; z++) {
            var pos = feet(x, z);
            if (z == -WALL || (pos.getZ() & 15) == 0) level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            boolean wall = x == GATE || Math.abs(z) == WALL || x == -12 || x == START + 10;
            for (int y = -1; y < (wall ? RAIL : 0); y++)
                level.setBlock(pos.above(y), Blocks.STONE_BRICKS.defaultBlockState(), 2);
        }
    }

    private void stage(MinecraftServer server, int now) throws ReflectiveOperationException {
        tasks = StockProbe.tasks();
        Initiative initiative = field(AgentManager.class, manager, "initiative");
        List<ConstructionJob> orders = field(AgentManager.class, manager, "commissions");
        scout = SiteStage.player(server, SCOUT);
        var builder = SiteStage.player(server, BUILDER);
        check(orders.isEmpty() && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                && tasks.storage().entries().isEmpty() && tasks.settlement.completed().isEmpty()
                && initiative.home(SCOUT) == null && builder.getInventory().isEmpty() && scout.getInventory().isEmpty(),
                "Expected an empty disposable settlement");
        SiteStage.put(builder, SITE.north(2));
        SiteStage.put(scout, feet(START, 0));
        SiteStage.kit(scout, PACK);
        scout.setHealth(15.6f);
        scout.getFoodData().setFoodLevel(food);
        scout.getFoodData().setSaturation(8); // Same initial reserve for the long approach in both cases.
        manager.mode(SCOUT, "civilization");
        manager.combat(SCOUT, true);
        // As in KitchenRecruitmentProbe, drive only the two competing dispatchers in production
        // order. Player physics, survival, task callbacks and their cooldowns run normally.
        var enabled = AgentManager.class.getDeclaredField("planningEnabled");
        var resumes = AgentManager.class.getDeclaredField("planningResumes");
        enabled.setAccessible(true);
        resumes.setAccessible(true);
        resumes.setInt(manager, now + limit());
        enabled.setBoolean(manager, false);
        deliver = AgentManager.class.getDeclaredMethod("deliverMeal", List.class, int.class);
        recruit = AgentManager.class.getDeclaredMethod("helpOnSite");
        supply = SchematicBuild.class.getDeclaredMethod("supply");
        deliver.setAccessible(true);
        recruit.setAccessible(true);
        supply.setAccessible(true);

        var model = new SchematicFile.Model("schem", 2, 1, 2, List.of("minecraft:air", "minecraft:bricks"),
                new short[]{1,1,1,1}, 4, 0, 0, 0, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("scout-rejoin.schem", model, recipes, Map.of());
        archive = new SchematicArchive(Path.of("scout-rejoin.json"));
        site = new SchematicBuild(plan, SITE, List.of(BUILDER), tasks, archive, recipes, null);
        tasks.claims().reserveYard(site, site.area());
        site.commissioned = true;
        orders.add(site);
        tasks.start(BUILDER, builder, UUID.randomUUID(), site.member(BUILDER), site::finished);
        staged = now;
    }

    private void observeApproach(int now) {
        var worker = tasks.job(SCOUT);
        Skill leg = field(worker.getClass(), worker, "siteApproach");
        if (leg != null && leg != approach) {
            approach = leg;
            Olympus.LOG.info("LAB_REJOIN attempt={} tick={} job={} feet={}", ++attempts, now, original, scout.blockPosition());
        }
        if (now - started > 9000 || !site.volunteers(SCOUT) || scout.getBlockX() <= SITE.getX() + GATE)
            throw blocked("Lost blocked approach", now);
    }

    private void openGate(ServerLevel level, int now) throws ReflectiveOperationException {
        var report = tasks.report(SCOUT);
        Map<Agent, Integer> opened = field(MealRequests.class, field(AgentManager.class, manager, "meals"), "opened");
        int waiting = now - opened.getOrDefault(SCOUT, now);
        Map<Agent, Integer> next = field(AgentManager.class, manager, "nextContribution");
        if (now - started <= 300 || attempts != 3 || !report.startsWith("failed ")
                || !report.contains("replanning the route to the yard") || site.volunteers(SCOUT)
                || site.approaches.ready(SCOUT, now) || scout.getBlockX() > SITE.getX() + GATE + 16
                || (food == 12 ? waiting < 300 : waiting != 0) || next.getOrDefault(SCOUT, 0) <= now
                || MealRequests.needs(scout) != (food == 12)) throw blocked("Unrepresentative failure", now);
        failed = now;
        stock(now, false, false);
        // The only scene change after dispatch. Remove the partition, leaving the entire floor intact.
        for (int z = 1 - WALL; z < WALL; z++) for (int y = 0; y < RAIL; y++) {
            var pos = feet(GATE, z).above(y);
            check(level.getBlockState(pos).is(Blocks.STONE_BRICKS), "Partition changed " + pos);
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        Olympus.LOG.info("LAB_REJOIN failed={} job={} elapsed={} feet={} food={} mealWait={} volunteerRetry={} reason={}",
                now, original, now - started, scout.blockPosition(), food, waiting, next.get(SCOUT), report);
    }

    private void dispatch(int now) throws ReflectiveOperationException {
        var before = jobId();
        deliver.invoke(manager, List.of(), now);
        if (before != null && !tasks.current(SCOUT, before)) throw blocked("Meal replaced active job " + before, now);
        var afterMeal = jobId();
        if (failed > 0 && offer == 0 && !tasks.busy(SCOUT) && scout.onGround() && Farm.ready(scout)
                && CrewBalance.round(List.of(site), Map.of(SCOUT, scout), now, a -> !tasks.busy(a)).containsKey(SCOUT)) {
            offer = now;
            Olympus.LOG.info("LAB_REJOIN offer={} delay={} feet={} clayDue={}", now, now - failed,
                    scout.blockPosition(), site.need().inputs().clay());
        }
        recruit.invoke(manager);
        if (afterMeal != null && !tasks.current(SCOUT, afterMeal)) throw blocked("Recruitment replaced active job " + afterMeal, now);
        if (tasks.job(SCOUT) instanceof FoodTrip trip && !tasks.current(SCOUT, hunt)) {
            hunt = jobId();
            hunting = true;
            BlockPos base = field(FoodTrip.class, trip, "home");
            Olympus.LOG.info("LAB_REJOIN hunt={} job={} base={} feet={} food={} hp={}", now, hunt, base,
                    scout.blockPosition(), scout.getFoodData().getFoodLevel(), scout.getHealth());
            if (failed == 0 || food == 16 || !base.equals(scout.blockPosition())) throw blocked("Unexpected hunt", now);
        }
    }

    private boolean observeReturn(int now) throws ReflectiveOperationException {
        if (window == 0 && site.approaches.ready(SCOUT, now)) {
            window = now;
            huntingAtWindow = tasks.current(SCOUT, hunt);
            Olympus.LOG.info("LAB_REJOIN cooldownExpired={} elapsed={} hunting={} job={} feet={} state={}",
                    now, now - failed, huntingAtWindow, jobId(), scout.blockPosition(), tasks.report(SCOUT));
        }
        if (rejoined == null && site.volunteers(SCOUT)) {
            rejoined = jobId();
            if (window == 0 || offer == 0 || original.equals(rejoined)) throw blocked("Unexpected rejoin", now);
            // Nobody counts on a pack whose bearer has just failed to get home. From the arrival on it counts in full, see below.
            Olympus.LOG.info("LAB_REJOIN joined={} job={} afterWindow={} feet={}", now, rejoined, now - window, scout.blockPosition());
        }
        if (rejoined != null && (!tasks.current(SCOUT, rejoined) || !site.volunteers(SCOUT)))
            throw blocked("Return ended before physical arrival", now);
        if (scout.getBlockX() < SITE.getX() + GATE) crossed = true;
        if (rejoined != null && crossed && site.away(scout.blockPosition()) <= 6 && scout.onGround()
                && scout.getBlockY() == SITE.getY() && !scout.isInLiquid()) {
            stock(now, true, true);
            Olympus.LOG.info("LAB_RESULT scene=scoutRejoin food={} elapsed={} hunt={} huntingAtWindow={} offer={} job={} feet={} pack={} verified=0",
                    food, now - started, hunt, huntingAtWindow, offer, rejoined, scout.blockPosition(), SchematicSupply.held(scout));
            for (var a : site.pause()) tasks.cancel(a, SiteStage.player(scout.level().getServer(), a));
            archive.close();
            return true;
        }
        if (now - failed > (food == 16 ? 3600 : FoodTrip.BUDGET + 9000)) throw blocked("No physical return", now);
        return false;
    }

    private void stock(int now, boolean assigned, boolean nearby) throws ReflectiveOperationException {
        SupplyPlan.Stock stock = field(SupplyPlan.class, supply.invoke(site), "stock");
        for (var item : PACK.entrySet()) {
            if (stock.packs().getOrDefault(item.getKey(), 0) != (assigned ? item.getValue() : 0)
                    || stock.here().getOrDefault(item.getKey(), 0) != (nearby ? item.getValue() : 0))
                throw blocked("Wrong crew stock " + stock, now);
        }
        Olympus.LOG.info("LAB_REJOIN tick={} packs={} onSite={}", now, stock.packs(), stock.here());
    }

    private void verify(int now) {
        if (!Survival.allowed(SCOUT, scout) || scout.getHealth() < 15.6f || !site.active()
                || !site.working(BUILDER) || site.verified() != 0 || !site.due().equals(Map.of("bricks", 4))
                || scout.getInventory().countItem(Items.CLAY_BALL) != 16
                || scout.getInventory().countItem(Items.SPRUCE_LOG) != 0 || previous != null && previous.distanceTo(scout.position()) > 1.5)
            throw blocked("Lost cargo, health, physical continuity or unpaid bill", now);
        previous = scout.position();
    }

    private UUID jobId() {
        Map<Agent, ?> jobs = field(Tasks.class, tasks, "jobs");
        var job = jobs.get(SCOUT);
        return job == null ? null : field(job.getClass(), job, "id");
    }

    private AssertionError blocked(String reason, int now) {
        return new AssertionError(reason + " tick=" + now + " job=" + jobId() + " state=" + tasks.report(SCOUT)
                + " feet=" + scout.blockPosition() + " food=" + scout.getFoodData().getFoodLevel()
                + " pack=" + SchematicSupply.held(scout) + " health=" + scout.getHealth() + " attempts=" + attempts + " failed=" + failed
                + " window=" + window + " hunt=" + hunt + " offer=" + offer + " site=" + site.actions());
    }
}
