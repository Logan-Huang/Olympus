package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable pair. The only difference at the end of a barren hunt is a ripe bush beside the hunter. */
public final class DistantMealProbe implements SiteLab {
    private static final Agent HUNTER = new Agent("Daedalus", "Daedalus");
    private static final List<Agent> ALL = List.of(new Agent("Atlas", "Atlas"), new Agent("Athena", "Athena"),
            new Agent("Apollo", "Apollo"), HUNTER);
    private static final List<Agent> CREW = ALL.subList(0, 3);
    private static final BlockPos HOME = new BlockPos(96, 106, 96), SOIL = HOME.south(660).below();
    private static final int RADIUS = 96;
    // A supplier keeps its crop cell busy while looking for seed. Leave work beyond three simultaneous claims.
    private static final int BEDS = 5;
    private final String scene = System.getProperty("olympus.test.labCase", "bush");
    private AgentManager manager;
    private Tasks tasks;
    private EntityPlayerMPFake p;
    private FoodTrip trip;
    private SchematicBuild site;
    private BlockPos bush;
    private int row = -RADIUS, staged, started, arrived, failed, joined, harvest, picked, yieldCount, hunger;
    private double farthest;
    private Skill previous;

    @Override public int limit() { return 10_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        int now = server.getTickCount();
        if (manager == null) {
            check(scene.equals("bare") || scene.equals("bush"), "Use bare or bush");
            manager = field(Olympus.class, null, "manager");
            tasks = StockProbe.tasks();
            var level = server.overworld();
            check(level.getSeed() == 20261217L && level.getOverworldClockTime() % 24000 < 12000, "Expected daylight SiteLab");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.tickRateManager().setTickRate(120);
            for (var agent : ALL) {
                command.accept("spawn " + agent.alias());
                command.accept("mode " + agent.alias() + " manual");
            }
            return false;
        }
        if (row <= 672) {
            for (int count = 0; count < 8 && row <= 672; count++) ground(server.overworld(), row++);
            return false;
        }
        if (p == null) {
            if (!SiteStage.here(server, ALL)) return false;
            check(tasks.activeCount() == 0 && tasks.claims().sites().isEmpty() && tasks.storage().entries().isEmpty()
                    && tasks.settlement.completed().isEmpty(), "Expected a fresh settlement");
            for (int i = 0; i < CREW.size(); i++) {
                var builder = SiteStage.player(server, CREW.get(i));
                SiteStage.put(builder, SOIL.offset(2 * (i - 1), 1, 2));
                SiteStage.kit(builder, Map.of());
            }
            server.overworld().setBlock(SOIL.north(2), SiteStage.state("stone_slab[type=top,waterlogged=true]"), 2);
            for (int x = 0; x < BEDS; x++)
                server.overworld().setBlock(bed(x), SiteStage.state("farmland[moisture=7]"), 2);
            p = SiteStage.player(server, HUNTER);
            SiteStage.put(p, HOME);
            SiteStage.kit(p, Map.of("wheat_seeds", 1, "dirt", 10, "gravel", 9, "wildflowers", 3));
            p.setHealth(17.16f);
            p.getFoodData().setFoodLevel(5);
            p.getFoodData().setSaturation(2);
            staged = now;
            return false;
        }
        if (now == staged + 10) {
            check(p.onGround() && p.blockPosition().equals(HOME) && FoodTrip.canDepart(p), "Unusable home");
            command.accept("sethome Daedalus");
            command.accept("combat Daedalus true");
            command.accept("mode Daedalus civilization");
        }
        check(p.isAlive() && p.getHealth() == 17.16f && p.getInventory().countItem(Items.WHEAT_SEEDS) == 1
                && p.getStats().getValue(Stats.ITEM_USED, Items.WHEAT_SEEDS) == 0, "Lost seed or health at " + p.position());
        var job = tasks.job(HUNTER);
        if (trip == null) {
            if (!(job instanceof FoodTrip hunt)) {
                check(now - staged < 2400, "Setup failed to dispatch a hunt at " + p.position() + " " + tasks.report(HUNTER));
                return false;
            }
            trip = hunt;
            started = now;
            check(HOME.equals(field(FoodTrip.class, trip, "home")) && Provisions.count(p) == 0, "Wrong hunt base or food");
            Olympus.LOG.info("LAB_PROGRESS scene=distantMeal case={} hunt={} home={} start={} food={}",
                    scene, now, HOME, p.position(), food());
        }
        if (job == trip) {
            farthest = Math.max(farthest, distance());
            check(now - started < 6000 && Provisions.count(p) == 0, "Barren hunt timed out or found food");
            if (site == null && trip.detail().startsWith("heading home")) commission(server);
            // The next task tick resolves the empty trip. A normal planning round may recruit on that same tick.
            if (arrived == 0 && trip.detail().equals("home")) opportunity(now);
            return false;
        }
        if (failed == 0) {
            MealRequests meals = field(AgentManager.class, manager, "meals");
            Map<Agent, Integer> after = field(MealRequests.class, meals, "tripAfter");
            Map<Agent, Integer> retry = field(MealRequests.class, meals, "retry");
            failed = after.getOrDefault(HUNTER, 0) - 3600;
            check(arrived > 0 && trip.detail().startsWith("food trip: found no game") && food() == hunger
                    && failed >= arrived && failed <= now && now - failed <= 1,
                    "Missing failed hunt callback " + trip.detail() + " now=" + now + " tripAfter=" + after.get(HUNTER));
            Olympus.LOG.info("LAB_PROGRESS scene=distantMeal failed={} age={} homeDistance={} reason={} localRetry={} tripAfter={}",
                    now, now - started, distance(), trip.detail(), retry.get(HUNTER), after.get(HUNTER));
        }
        if (previous != job || now == failed) {
            previous = job;
            Olympus.LOG.info("LAB_PROGRESS scene=distantMeal elapsed={} job={} volunteer={} feet={} food={} detail={}",
                    now - failed, tasks.skill(HUNTER), site.volunteers(HUNTER), p.position(), food(), tasks.report(HUNTER));
        }
        if (site.volunteers(HUNTER) && joined == 0) {
            check(job != null && site.away(p.blockPosition()) >= 640, "Missing distant work");
            joined = now;
        }
        if (bush == null) {
            check(food() == hunger && Provisions.count(p) == 0, "Unexpected meal in bare control");
            if (now - failed >= 200)
                throw new AssertionError("Control did not reproduce an offer " + site.need() + " " + tasks.report(HUNTER));
            if (joined == 0) return false;
        } else if (!ate(now, job)) return false;
        Olympus.LOG.info("LAB_RESULT scene=distantMeal case={} failed={} joined={} harvest={} pickup={} used={} food={} seed=1",
                scene, failed, joined, harvest, picked, p.getStats().getValue(Stats.ITEM_USED, Items.SWEET_BERRIES), food());
        return true;
    }

    // The deep flat floor would disqualify a miner. Give both cases a dry connected surface with closed edges.
    private static void ground(ServerLevel level, int z) {
        int width = z <= RADIUS ? RADIUS : z >= 648 ? 12 : 5;
        for (int x = -width; x <= width; x++) {
            var at = HOME.offset(x, 0, z);
            if (x == -width || (at.getX() & 15) == 0) level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at.below(), Blocks.DIRT.defaultBlockState(), 2);
            if (Math.abs(x) == width || z == -RADIUS || z == 672 || (z == RADIUS || z == 648) && Math.abs(x) >= 5)
                for (int y = 0; y < 3; y++) level.setBlock(at.above(y), Blocks.STONE.defaultBlockState(), 2);
        }
    }

    private double distance() { return Math.hypot(p.getX() - HOME.getX() - .5, p.getZ() - HOME.getZ() - .5); }
    private int food() { return p.getFoodData().getFoodLevel(); }
    private static BlockPos bed(int x) { return SOIL.offset(x - BEDS / 2, 0, 0); }

    private void commission(MinecraftServer server) {
        check(!CREW.contains(HUNTER) && CREW.stream().noneMatch(tasks::busy), "Builders unavailable");
        var hydrated = SiteStage.state("farmland[moisture=7]");
        for (int x = 0; x < BEDS; x++)
            check(server.overworld().getBlockState(bed(x)) == hydrated && server.overworld().getBlockState(bed(x).above()).isAir(),
                    "Expected hydrated, unsown bed at " + bed(x));
        var book = SchematicRecipes.capture(server);
        var cells = new short[2 * BEDS];
        Arrays.fill(cells, BEDS, cells.length, (short) 1);
        var model = new SchematicFile.Model("schem", BEDS, 2, 1, List.of("minecraft:farmland[moisture=7]", "minecraft:wheat[age=0]"),
                cells, cells.length, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("Studio-Site-Distant-Meal.schem", model, book, Map.of());
        BlueprintLibrary library = field(AgentManager.class, manager, "library");
        library.recipes(book);
        try {
            var preview = BlueprintLibrary.class.getDeclaredField("schematic");
            preview.setAccessible(true);
            preview.set(library, plan);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        manager.launchSchematic(new CrewOrder<>(CREW, Map.of(), Set.of()), SOIL, true);
        site = manager.schematicBuild();
        check(site.origin.equals(bed(0)), "Crop row missed the staged beds");
        check(tasks.job(HUNTER) == trip && !site.volunteers(HUNTER), "Commission interrupted hunt");
    }

    private void opportunity(int now) {
        check(site != null, "Hunt reached home before commissioning the row");
        boolean ready = Farm.ready(p), hungry = MealRequests.needs(p), under = CaveAscent.underBank(p);
        int slot = p.getInventory().getFreeSlot();
        Olympus.LOG.info("LAB_PROGRESS scene=distantMeal case={} active={} out={} homeDistance={} feet={} grounded={} ready={} "
                        + "food={} hungry={} underBank={} slot={}", scene, site.active(), farthest, distance(), p.position(),
                p.onGround(), ready, food(), hungry, under, slot);
        check(site.active() && farthest >= 20 && distance() <= 3.5 && p.getBlockY() == HOME.getY()
                && p.onGround() && ready && food() == 5 && hungry && !under && slot >= 0, "Invalid return at " + p.position());
        var need = site.need();
        var pack = SchematicSupply.held(p);
        int away = site.away(p.blockPosition());
        boolean approach = site.approaches.ready(HUNTER, now), idle = site.idled.ready(HUNTER, now);
        int other = need.inputs().brings(pack, need.lacking("white_wool"));
        int open = need.open().getOrDefault("wheat_seeds", 0), lacking = need.lacking("wheat_seeds");
        Olympus.LOG.info("LAB_PROGRESS scene=distantMeal case={} away={} approachReady={} idleReady={} room={} otherInputs={} "
                        + "openSeeds={} lacking={} welcomes={} waitsFor={} busy={} parked={} need={} pack={}",
                scene, away, approach, idle, need.room(), other, open, lacking, need.welcomes(pack), need.waitsFor(pack),
                field(SchematicBuild.class, site, "busy"), field(SchematicBuild.class, site, "parked"), need, pack);
        // Only the seed qualifies. Exclude offers for generic hands or some other ingredient in the pack.
        check(away >= 640 && approach && idle && need.room() == 0 && other == 0
                && open > 0 && lacking == BEDS && need.welcomes(pack) && need.waitsFor(pack) == 1,
                "Missing surveyed seed shortage " + need + " pack=" + pack);
        check(Provisions.berries(p, tasks.claims()) == null && Provisions.witnessedMeal(p) == null, "Unexpected local food");
        arrived = now;
        hunger = food();
        if (scene.equals("bush")) {
            var feet = p.blockPosition();
            // Beside the last stride, outside the player's hitbox.
            bush = Math.abs(p.getDeltaMovement().x) > Math.abs(p.getDeltaMovement().z)
                    ? p.getZ() > feet.getZ() + .5 ? feet.north() : feet.south()
                    : p.getX() > feet.getX() + .5 ? feet.west() : feet.east();
            check(p.level().getBlockState(bush).isAir() && p.level().getBlockState(bush.below()).is(Blocks.DIRT),
                    "Missing space for bush");
            p.level().setBlockAndUpdate(bush, Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
            check(reachable(), "Bush was not a legal, visible opportunity at " + bush);
        }
        Olympus.LOG.info("LAB_PROGRESS scene=distantMeal opportunity={} case={} bush={} feet={}", now, scene, bush, p.position());
    }

    private boolean reachable() {
        boolean yard = tasks.claims().inYard(bush), free = tasks.claims().availableStation(p, bush);
        boolean hit = Sight.aim(p, bush, Vec3.atCenterOf(bush)) != null, ripe = Provisions.berries(p, tasks.claims()) != null;
        Olympus.LOG.info("LAB_PROGRESS scene=distantMeal bush={} inYard={} unclaimed={} hit={} eligible={}", bush, yard, free, hit, ripe);
        return !yard && free && hit && ripe;
    }

    private boolean ate(int now, Skill job) {
        var stats = p.getStats();
        int receipts = stats.getValue(Stats.ITEM_PICKED_UP, Items.SWEET_BERRIES);
        int used = stats.getValue(Stats.ITEM_USED, Items.SWEET_BERRIES);
        var state = p.level().getBlockState(bush);
        check(state.is(Blocks.SWEET_BERRY_BUSH) && stats.getValue(Stats.BLOCK_MINED, Blocks.SWEET_BERRY_BUSH) == 0
                && receipts == p.getInventory().countItem(Items.SWEET_BERRIES) + used && food() == hunger + 2 * used,
                "Bush lost or food accounting mismatch");
        if (harvest == 0 && state.getValue(SweetBerryBushBlock.AGE) == 1) {
            check(job instanceof Provisions && bush.equals(field(Provisions.class, job, "bush"))
                    && tasks.claims().inUse(p, bush) && p.getMainHandItem().isEmpty(), "Unverified berry harvest");
            for (var drop : Recovery.candidates(p, 4))
                if (drop.getItem().is(Items.SWEET_BERRIES)) yieldCount += drop.getItem().getCount();
            check(yieldCount == 2 || yieldCount == 3, "Missing vanilla berry drop");
            harvest = now;
        }
        check(receipts <= yieldCount, "Outside berry pickup");
        if (receipts > 0 && picked == 0) picked = now;
        if (joined > 0 && picked == 0) {
            check(harvest > 0 || reachable(), "No longer a witnessed opportunity at dispatch");
            throw new AssertionError("Distant volunteer skipped local meal after " + (joined - failed)
                    + " ticks, harvest=" + harvest + " picked=" + picked + " food=" + food() + " " + tasks.report(HUNTER));
        }
        check(now - failed < 320 && distance() <= 8, "No meal before departure, joined=" + joined
                + " harvest=" + harvest + " picked=" + picked + " " + tasks.report(HUNTER));
        return used > 0 && receipts == yieldCount && picked > harvest && harvest >= failed;
    }
}
