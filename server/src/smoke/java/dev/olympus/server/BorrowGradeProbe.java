package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.SiteStage.player;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. An empty repairer must leave the verified grade alone even after
 * finding only stone. -PlabCase=stone removes the two distant soil patches as well. */
public final class BorrowGradeProbe implements SiteLab {
    private static final Agent BUILDER = new Agent("Hermes", "Hermes"), WORKER = new Agent("Atlas", "Atlas");
    private static final List<Agent> CREW = List.of(BUILDER, WORKER);
    private static final BlockPos GRADE = new BlockPos(216, SiteStage.FLOOR - 1, 216);
    private static final BlockPos HOLE = GRADE.east(15);
    private final boolean stone = "stone".equals(System.getProperty("olympus.test.labCase"));
    private final BitSet grade = new BitSet();
    private Tasks tasks;
    private SchematicBuild build;
    private SchematicArchive archive;
    private Creeper creeper;
    private Craters.Crater crater;
    private CraterFill fill;
    private BorrowSoil borrow;
    private BlockPos goal;
    private Tasks.Completion end;
    private int column = -23;
    private int tick, staged, blasted, started, attempts, refused, refusedAt, firstCut, firstPickup, returned, paid;
    private boolean arrived;
    private int cuts, pickups, held;
    private long released;

    @Override public int limit() { return 10_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++tick == 1) {
            check(level.getSeed() == 20261217L && level.getGameRules().get(GameRules.MOB_GRIEFING),
                    "Setup needs the disposable SiteLab flat world with blast damage");
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var agent : CREW) command.accept("spawn " + agent.alias());
            return false;
        }
        if (started == 0) {
            check(tick < 1200, "Setup timeout, grade=" + staged + " blast=" + blasted + " recorded=" + crater);
            if (!SiteStage.here(server, CREW)) return false;
            if (staged == 0) {
                if (tasks == null) {
                    for (var agent : CREW) command.accept("mode " + agent.alias() + " manual");
                    tasks = StockProbe.tasks();
                    archive = HomeStoreProbe.archive();
                    check(archive.sites().isEmpty() && tasks.claims().sites().isEmpty() && Craters.view(level).isEmpty(),
                            "Setup requires an empty SiteLab");
                    SiteStage.put(player(server, BUILDER), GRADE.west(2).above());
                    SiteStage.put(player(server, WORKER), GRADE.north(4).above());
                    server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
                }
                if (column <= 45) {
                    for (int i = 0; i < 3 && column <= 45; i++) terrain(level, column++);
                    return false;
                }
                stage(server);
            } else if (creeper == null) {
                if (tick - staged >= 50 && level.isPositionEntityTicking(HOLE) && GRADE.equals(Craters.home(level, HOLE)))
                    blast(level);
            } else if (!creeper.isAlive()) {
                if (blasted == 0) settle(level, player(server, WORKER));
                else if (tick - blasted >= 5) dispatch(level, player(server, WORKER));
            }
            return false;
        }

        // Only observations from here. The manager runs the original assignment, including all retries.
        var p = player(server, WORKER);
        check(p != null && p.isAlive() && p.getHealth() == p.getMaxHealth(), "Worker lost or hurt");
        check(tick - started < 8500, "Repair timeout at " + p.blockPosition() + " " + fill.detail());
        intact(level);
        // A pickup can finish the borrow in this same tick. Account for its stock before closing the leg.
        observeStock(p);
        observeBorrow(p);
        if (end == null) {
            check(tasks.assigned(WORKER, fill), "Lost the claimed repair");
            return false;
        }
        check(crater.worker == null && crater.lease == 0, "Repair kept its lease");
        if (stone) {
            check(end.status().equals("failed") && end.detail().contains("no fill material")
                    && attempts == 3 && refused == 3 && cuts == 0 && pickups == 0 && paid == 0
                    && crater.failures == 1 && crater.retryAt == released + 600
                    && Craters.remembered(level, crater) && Craters.recorded(level, HOLE),
                    "Missing bounded material failure or cooldown " + end + " retry=" + (crater.retryAt - released));
            boolean due = level.getGameTime() >= crater.retryAt;
            check(Craters.available(level) == due, "Unexpected crater eligibility at " + (level.getGameTime() - released));
            if (!due) return false;
        } else {
            check(end.status().equals("succeeded") && attempts >= 2 && refusedAt > 0 && firstCut > refusedAt
                    && firstPickup > firstCut && returned > firstPickup && paid >= returned
                    && !Craters.recorded(level, HOLE) && !Craters.remembered(level, crater),
                    "No paid return after refusal " + end + " attempts=" + attempts + " paid=" + paid);
        }
        Olympus.LOG.info("BORROW_RESULT stone={} attempts={} refused={} cuts={} pickups={} held={} used={} grade={} " +
                        "cutAt={} pickupAt={} returnAt={} paidAt={} cooldown={} status={} ticks={}",
                stone, attempts, refused, cuts, pickups, held, paid == 0 ? 0 : 1, build.verified(),
                firstCut, firstPickup, returned, paid, level.getGameTime() - released, end.status(), tick - started);
        return true;
    }

    // Flat, fully backed. The nearest exit is east. Both alternate diagonals get the same terrain.
    private void terrain(ServerLevel level, int x) {
        for (int z = -44; z <= 44; z++) {
            var at = HOLE.offset(x, 0, z);
            boolean pad = Math.max(Math.abs(x), Math.abs(z)) <= 5;
            // Oblique blast rays can pass through the single dirt cap into neighbouring
            // columns. Back the entire pad through SiteLab's three buried dirt layers.
            if (pad) for (int depth = 1; depth <= 3; depth++)
                level.setBlock(at.below(depth), Blocks.OBSIDIAN.defaultBlockState(), 2);
            var block = at.equals(HOLE) || !stone && patch(at) ? Blocks.DIRT
                    : pad ? Blocks.OBSIDIAN : Blocks.STONE;
            level.setBlock(at, block.defaultBlockState(), 2);
        }
    }

    private void stage(MinecraftServer server) {
        var level = server.overworld();
        var builder = player(server, BUILDER);
        for (var a : CREW) SiteStage.kit(player(server, a), Map.of());

        // Recheck the physical dirt under a still-unpaid deck using a real worker's site survey.
        var cells = new short[18];
        for (int i = 0; i < cells.length; i++) cells[i] = (short) (i < 9 ? 1 : 2);
        var model = new SchematicFile.Model("schem", 3, 2, 3,
                List.of("minecraft:air", "minecraft:dirt", "minecraft:oak_planks"), cells, 18, 0, 0, 0, 1)
                .withSections(null, 1);
        var recipes = SchematicRecipes.capture(server);
        var plan = SchematicPlan.analyze("Studio-Site-BorrowGrade.schem", model, recipes, Map.of());
        var corner = GRADE.offset(-1, 0, -1);
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            if (!target.item().equals("dirt")) continue;
            grade.set(t);
            level.setBlock(corner.offset(target.x(), target.y(), target.z()), Blocks.DIRT.defaultBlockState(), 2);
        }
        check(grade.cardinality() == 9 && plan.targets.size() == 18, "Setup needs nine grade cells");
        var prior = new SchematicArchive.Site(plan.fingerprint, plan.name, corner.getX(), corner.getY(), corner.getZ(),
                3, 2, 3, 18, SchematicArchive.encode(grade), List.of(), false, true);
        build = new SchematicBuild(plan, corner, List.of(BUILDER), tasks, archive, recipes, prior);
        tasks.claims().reserveYard(build, build.area());
        check(build.verified() == 0, "Receipt credited before survey");
        var survey = build.member(BUILDER);
        survey.tick(builder);
        survey.stop(builder);
        build.checkpoint();
        intact(level);
        staged = tick;
        Olympus.LOG.info("BORROW_SETUP stone={} grade={} yard={} hole={}", stone, build.verified(), GRADE, HOLE);
    }

    private static boolean patch(BlockPos at) {
        int dx = at.getX() - HOLE.getX(), dz = Math.abs(at.getZ() - HOLE.getZ());
        return at.getY() == HOLE.getY() && dx >= 20 && dx <= 40 && dz >= 16 && dz <= 39;
    }

    private void intact(ServerLevel level) {
        check(build.active() && build.verified() == 9 && tasks.claims().inYard(GRADE)
                && archive.sites().size() == 1 && archive.sites().getFirst().running()
                && archive.sites().getFirst().done().equals(grade), "Verified grade receipt changed");
        for (var at : BlockPos.betweenClosed(GRADE.offset(-1, 0, -1), GRADE.offset(1, 0, 1)))
            check(level.getBlockState(at).is(Blocks.DIRT), "Grade lost at " + at);
    }

    private void blast(ServerLevel level) {
        check(!tasks.claims().inYard(HOLE) && Craters.inZone(level, HOLE) && !Craters.plot(level, HOLE)
                && Craters.inZone(level, HOLE.east(18)) && !Craters.inZone(level, HOLE.east(20)),
                "Setup has a different exclusion boundary");
        creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.EVENT);
        check(creeper != null, "No fixture creeper");
        creeper.snapTo(Vec3.atBottomCenterOf(HOLE.above()));
        creeper.setNoAi(true);
        creeper.ignite();
        check(level.addFreshEntity(creeper), "Blast setup rejected");
    }

    private void settle(ServerLevel level, EntityPlayerMPFake p) {
        check(level.getBlockState(HOLE).isAir() && Craters.view(level).size() == 1, "Expected one recorded blast");
        crater = Craters.view(level).getFirst();
        check(crater.kind == CraterPlan.Kind.BLAST && crater.center.equals(HOLE.above())
                && crater.cells.equals(Map.of(HOLE, "dirt")), "Unexpected blast geometry " + crater.cells);
        // Isolate a shortage after the blast. No loose fill or other supplies at dispatch.
        for (var drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(HOLE).inflate(10))) drop.discard();
        SiteStage.put(p, HOLE.east(3).above());
        blasted = tick;
    }

    private void dispatch(ServerLevel level, EntityPlayerMPFake p) {
        intact(level);
        check(p.getInventory().isEmpty() && p.blockPosition().equals(HOLE.east(3).above())
                && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DIRT) == 0
                && p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIRT) == 0
                && p.getStats().getValue(Stats.ITEM_USED, Items.DIRT) == 0, "Unclean repairer setup");
        var job = Craters.offer(WORKER, p, tasks);
        check(job instanceof CraterFill && WORKER.id().equals(crater.worker), "Crater not eligible at dispatch");
        fill = (CraterFill) job;
        tasks.start(WORKER, p, UUID.randomUUID(), fill, result -> {
            end = result;
            released = level.getGameTime();
        });
        started = tick;
        Olympus.LOG.info("BORROW_START stone={} grade={} crater={} worker={}", stone, build.verified(), HOLE, p.blockPosition());
    }

    private void observeBorrow(EntityPlayerMPFake p) {
        Skill child = field(CraterFill.class, fill, "child");
        if (borrow != null && child != borrow) {
            Olympus.LOG.info("BORROW_END attempt={} site={} feet={} reason={} age={}", attempts, goal, p.blockPosition(),
                    borrow.detail(), tick - started);
            if (attempts == 1 || stone) {
                check(arrived && borrow.detail().equals("no diggable soil in sight") && cuts == 0 && pickups == 0,
                        "Stone trial did not reach a dry search, got " + borrow.detail() + " at " + p.blockPosition());
                refused++;
                if (refusedAt == 0) refusedAt = tick - started;
            }
            borrow = null;
        }
        if (!(child instanceof BorrowSoil next)) return;
        if (borrow == null) {
            borrow = next;
            attempts++;
            goal = null;
            arrived = false;
        }
        if (goal != null) {
            if (p.blockPosition().closerThan(goal, 6)) arrived = true;
            return;
        }
        goal = field(BorrowSoil.class, borrow, "site");
        if (goal == null) return;
        var ground = goal.below();
        check(!Craters.inZone(p.level(), ground) && (attempts == 1 ? ground.equals(HOLE.east(26)) : patch(ground))
                && p.level().isLoaded(ground) && p.level().getBlockState(ground).is(attempts == 1 || stone ? Blocks.STONE : Blocks.DIRT),
                "Unexpected destination or unloaded setup for attempt " + attempts + " at " + ground);
        Olympus.LOG.info("BORROW_GOAL attempt={} site={} age={}", attempts, goal, tick - started);
    }

    private void observeStock(EntityPlayerMPFake p) {
        var stats = p.getStats();
        int age = tick - started;
        int mined = stats.getValue(Stats.BLOCK_MINED, Blocks.DIRT);
        int picked = stats.getValue(Stats.ITEM_PICKED_UP, Items.DIRT);
        int used = stats.getValue(Stats.ITEM_USED, Items.DIRT);
        int stock = p.getInventory().countItem(Items.DIRT);
        if (mined != cuts) {
            BlockPos at = borrow == null ? null : field(BorrowSoil.class, borrow, "last");
            check(!stone && attempts > 1 && arrived && refused > 0 && mined == cuts + 1 && at != null && patch(at)
                    && !Craters.inZone(p.level(), at) && p.level().getBlockState(at).isAir(), "Unexpected cut at " + at);
            if (firstCut == 0) firstCut = age;
            cuts = mined;
            Olympus.LOG.info("BORROW_CUT age={} at={} cuts={}", age, at, cuts);
        }
        check(picked <= cuts && stock + used == picked && used <= 1 && stats.getValue(Stats.BLOCK_MINED, Blocks.STONE) == 0
                && stats.getValue(Stats.BLOCK_MINED, Blocks.GRASS_BLOCK) == 0, "Unbalanced soil inventory");
        if (picked != pickups) {
            check(borrow != null && firstCut > 0 && !Craters.inZone(p.level(), p.blockPosition()), "Unexpected dirt source");
            if (firstPickup == 0) firstPickup = age;
            pickups = picked;
            Olympus.LOG.info("BORROW_PICKUP age={} feet={} held={} pickups={}", age, p.blockPosition(), stock, pickups);
        }
        if (returned == 0 && pickups > 0 && held > 0 && p.blockPosition().closerThan(HOLE, 6)) returned = age;
        if (used > 0 && paid == 0) {
            check(returned > 0 && held == stock + 1 && p.blockPosition().closerThan(HOLE, 6), "No physical return and debit");
            paid = age;
        }
        held = stock;
        check(used == (int) field(CraterFill.class, fill, "placed") && (used == 0
                ? p.level().getBlockState(HOLE).isAir() : p.level().getBlockState(HOLE).is(Blocks.DIRT)),
                "Crater state disagrees with payment");
    }
}
