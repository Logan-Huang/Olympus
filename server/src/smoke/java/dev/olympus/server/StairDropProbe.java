package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Paired solo owner recovery. Only the outside ground damage differs. No intervention after the shot. */
public final class StairDropProbe implements SiteLab {
    private static final Agent OWNER = new Agent("Atlas", "Atlas");
    private static final BlockPos SITE = new BlockPos(96, SiteStage.FLOOR, 96);
    private static final BlockPos SPAWN = SITE.east(20), HOLE = SPAWN.east(24).below();
    private static final Item STAIRS = Items.COBBLED_DEEPSLATE_STAIRS;
    private static final int LOAD = 20;
    private final String trial = System.getProperty("olympus.test.labCase", "plain");
    private final boolean crater = switch (trial) {
        case "plain" -> false;
        case "crater", "twoCraters" -> true;
        default -> throw new IllegalArgumentException("Expected plain, crater or twoCraters");
    };
    // Independent sight check. No death warning or hazard cache shared with the planner.
    private final Salvage sight = new Salvage();
    private Tasks tasks;
    private Reflexes reflexes;
    private Map<Agent, UUID> surveys;
    private EntityPlayerMPFake original, owner;
    private Skeleton archer;
    private Craters.Crater blast;
    private Craters.Crater second;
    private CraterFill firstJob;
    private Map<UUID, Integer> scans;
    private int released = -1, decision = -1, preempted = -1, nextScan;
    private boolean chosePickup, readyBefore;
    private Recovery report;
    private Vec3 site;
    private long death;
    private Skill previous;
    private int tick, staged, pickedBefore, usedBefore, craftedBefore;
    private int clear = -1, safe = -1, free = -1, repair = -1, recovery = -1, visible = -1;
    private int repairTicks, safeTicks, safeRepair, safeOther, changes, visibleSafe = -1;

    @Override public int limit() { return 6600; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++tick == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            var level = server.overworld();
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            command.accept("spawn Atlas");
            return false;
        }
        if (staged == 0) {
            if (!SiteStage.here(server, List.of(OWNER))) return false;
            command.accept("mode Atlas manual");
            tasks = StockProbe.tasks();
            var level = server.overworld();
            check(level.getSeed() == 20261217L && tasks.activeCount() == 0 && tasks.claims().sites().isEmpty()
                    && Craters.view(level).isEmpty(), "Expected a fresh flat SiteLab");
            AgentManager manager = field(Olympus.class, null, "manager");
            reflexes = field(AgentManager.class, manager, "reflexes");
            surveys = field(AgentManager.class, manager, "independentForage");
            original = SiteStage.player(server, OWNER);
            SiteStage.put(original, SITE);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), SPAWN, 0, 0));
            server.tickRateManager().setTickRate(100);
            staged = tick;
            return false;
        }
        if (tick - staged < 200) return false;
        if (archer == null) {
            launch(command);
            return false;
        }
        var p = SiteStage.player(server, OWNER);
        if (p == original || p == null) {
            check(tick - staged < 240, "No ordinary arrow death and respawn");
            return false;
        }
        if (owner == null) witness(p);
        check(p == owner && p.isAlive(), "Second death or replacement");
        return observe(p, Math.toIntExact(p.level().getGameTime() - death));
    }

    private void launch(Consumer<String> command) {
        var level = original.level();
        check(original.onGround() && original.blockPosition().equals(SITE) && original.getInventory().isEmpty()
                && !tasks.busy(OWNER), "Unexpected starting position, items or work");
        level.getChunkAt(HOLE);
        // Same settlement marker in both trials. A shallow 21-cell recorded blast beyond the respawn,
        // away from the recovery walk. No loose fill, artificial lease or assigned repair job.
        tasks.claims().reserveYard(new AABB(HOLE.north(12).above()));
        check(Craters.inZone(level, HOLE) && !tasks.claims().inYard(HOLE) && Protection.permits(original, HOLE),
                "Outside repair not permitted");
        if (crater) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
                if (x * x + z * z > 5) continue;
                var at = HOLE.offset(x, 0, z);
                var before = level.getBlockState(at);
                check(before.is(Blocks.GRASS_BLOCK) && !Craters.plot(level, at), "Not open grass " + at);
                Craters.lost(level, at, before, Vec3.atCenterOf(HOLE));
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
            check(Craters.view(level).size() == 1, "Missing blast record");
            blast = Craters.view(level).getFirst();
            check(blast.cells.size() == 21 && blast.worker == null, "Wrong damage or preassigned crater");
            if (trial.equals("twoCraters")) {
                // Beyond both the first repair and its return path. No touching faces or shared blast center.
                var at = HOLE.east(12);
                level.getChunkAt(at);
                var before = level.getBlockState(at);
                check(before.is(Blocks.GRASS_BLOCK) && Craters.inZone(level, at) && !Craters.plot(level, at)
                        && !tasks.claims().inYard(at) && Protection.permits(original, at), "Invalid second repair");
                Craters.lost(level, at, before, Vec3.atCenterOf(at));
                level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
                second = Craters.view(level).stream().filter(c -> c.center.equals(at)).findFirst().orElseThrow();
                check(second != blast && second.worker == null && second.cells.size() == 1
                        && Craters.view(level).size() == 2, "Second blast must have its own unclaimed record");
                scans = field(Salvage.class, tasks.claims().salvage, "next");
                Olympus.LOG.info("LAB_STAIR_CHOICE first={} second={}", HOLE.toShortString(), at.toShortString());
            }
        }
        check(Craters.available(level) == crater, "Unexpected repair availability");
        SiteStage.kit(original, Map.of("cobbled_deepslate_stairs", LOAD));
        original.setHealth(1);
        original.getFoodData().setFoodLevel(16);
        original.getFoodData().setSaturation(0);
        pickedBefore = original.getStats().getValue(Stats.ITEM_PICKED_UP, STAIRS);
        usedBefore = original.getStats().getValue(Stats.ITEM_USED, STAIRS);
        craftedBefore = original.getStats().getValue(Stats.ITEM_CRAFTED, STAIRS);
        archer = EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
        check(archer != null, "No skeleton");
        archer.snapTo(Vec3.atBottomCenterOf(SITE.west(3)), -90, 0);
        archer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        archer.setNoAi(true);
        check(level.addFreshEntity(archer) && original.hasLineOfSight(archer), "Blocked shot");
        var arrow = new Arrow(level, archer, new ItemStack(Items.ARROW), archer.getMainHandItem());
        var delta = original.getEyePosition().subtract(arrow.position());
        arrow.shoot(delta.x, delta.y, delta.z, 2.4f, 0);
        // The shooter burns out under normal damage before the 600-tick warning ends, even without daylight.
        archer.igniteForSeconds(25);
        command.accept("mode Atlas civilization");
        check(level.addFreshEntity(arrow), "No arrow");
        Olympus.LOG.info("LAB_STAIR_DROP shot crater={} load={} respawn={} cells={}", crater, LOAD,
                SPAWN.toShortString(), blast == null ? 0 : blast.cells.size());
    }

    private void witness(EntityPlayerMPFake p) {
        owner = p;
        check(original.getLastHurtByMob() == archer && p.getInventory().isEmpty()
                && p.blockPosition().equals(SPAWN), "Expected empty owner at respawn after skeleton shot " + p.position());
        var salvage = tasks.claims().salvage;
        ArrayDeque<Recovery> reports = field(Salvage.class, salvage, "reports");
        check(reports.size() == 1, "Expected one witnessed loss, saw " + reports.size());
        report = reports.getFirst();
        death = field(Recovery.class, report, "when");
        site = field(Recovery.class, report, "site");
        Map<UUID, Item> drops = field(Recovery.class, report, "witnessed");
        int total = field(Recovery.class, report, "total");
        check(report.personal(p) && drops.size() == 1 && drops.containsValue(STAIRS)
                && total == LOAD, "Missing exact stair receipt");
        check(salvage.unsafeReturn(p, site) && !report.available(p), "No unarmed warning");
        check(archer.isAlive() && p.hasLineOfSight(archer) && !sight.safePath(p, site),
                "Missing visible enemy veto independent of warning");
        Olympus.LOG.info("LAB_STAIR_DROP witnessed={} warning=true enemyVeto=true crater={}", total, crater);
    }

    private boolean observe(EntityPlayerMPFake p, int age) {
        var job = tasks.job(OWNER);
        boolean filling = job instanceof CraterFill && blast != null && OWNER.id().equals(blast.worker);
        boolean collecting = job == report || job != null && job.detail().startsWith("collecting personal supplies");
        int held = p.getInventory().countItem(STAIRS);
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, STAIRS) - pickedBefore;
        check(picked == held && held <= LOAD && p.getStats().getValue(Stats.ITEM_USED, STAIRS) == usedBefore
                && p.getStats().getValue(Stats.ITEM_CRAFTED, STAIRS) == craftedBefore, "Stair balance " + picked + "/" + held);
        boolean warned = tasks.claims().salvage.unsafeReturn(p, site);
        check(warned == (age < 600 && !Combat.readyForArrows(p)), "Warning mismatch at " + age);
        check(!warned || !collecting && held == 0, "Premature recovery at " + age);
        if (!archer.isAlive() && clear < 0) clear = age;
        if (filling) {
            if (repair < 0) repair = age;
            repairTicks++;
        }
        if (collecting && recovery < 0) recovery = age;
        boolean opened = false;
        boolean opportunity = clear >= 0 && report.available(p) && p.onGround() && Farm.ready(p)
                && p.getInventory().getFreeSlot() >= 0 && Protection.canWalk(p, p.blockPosition())
                && !MealRequests.needs(p) && !reflexes.requestsFood(OWNER) && reflexes.state(OWNER).isEmpty()
                && sight.safePath(p, site);
        if (second != null && held == 0) choice(p, age, job, opportunity, collecting);
        if (opportunity) {
            if (safe < 0) { safe = age; opened = true; }
            safeTicks++;
            if (filling) safeRepair++;
            else if (!tasks.busy(OWNER) || tasks.surveyingTimber(OWNER, surveys.get(OWNER))) {
                if (free < 0) { free = age; opened = true; }
            } else if (!collecting) safeOther++;
        }
        // Report a visible, collectible stack separately from eligibility to walk to a remembered loss.
        if ((visible < 0 || opportunity && visibleSafe < 0) && p.position().distanceToSqr(site) <= 24 * 24
                && (opened || collecting || age % 10 == 0)) {
            for (var drop : Recovery.candidates(p, 24)) {
                if (!Recovery.visible(p, drop) || !report.recognizes(drop) || drop.getItem().getCount() != LOAD
                        || drop.hasPickUpDelay() || !Salvage.unclaimed(drop)) continue;
                if (visible < 0) visible = age;
                if (opportunity && sight.safePath(p, drop.position())) visibleSafe = age;
                opened = true;
            }
        }
        if (job != previous && ++changes <= 20 || opened || age == 600 || age == 5400 || held == LOAD || age >= 5800)
            Olympus.LOG.info("LAB_STAIR_DROP crater={} age={} at={} job={} shooterGone={} warned={} seen={} seenSafe={} safe={} free={} "
                    + "repair={} repairTicks={} safeTicks={} safeRepair={} safeOther={} recovery={} picked={} held={}",
                    crater, age, p.blockPosition().toShortString(), job == null ? "idle" : job.skillName() + "/" + job.detail(),
                    clear, warned, visible, visibleSafe, safe, free, repair, repairTicks, safeTicks, safeRepair, safeOther,
                    recovery, picked, held);
        previous = job;
        check(held == LOAD || age < 5800, "Receipt window elapsed without physical pickup");
        if (held != LOAD) return false;
        check(clear >= 0 && clear < 600 && safe >= 0 && (repair >= 0) == crater,
                "Inconclusive pair: enemy, safe owner opportunity or actual competing repair missing");
        if (second != null) {
            check(preempted < 0, "Fresh crater assignment ahead of eligible pickup at " + preempted);
            check(decision >= 0 && chosePickup, "Did not witness pickup chosen with another repair available");
        }
        return true;
    }

    private void choice(EntityPlayerMPFake p, int age, Skill job, boolean opportunity, boolean collecting) {
        // Planning runs at START_SERVER_TICK. Sample readiness at the preceding END_SERVER_TICK.
        // A real scan advances this owner's next scan deadline, even if no work was selected.
        boolean ready = readyBefore;
        int before = nextScan;
        nextScan = scans.getOrDefault(p.getUUID(), 0);
        boolean scanned = nextScan > before;
        readyBefore = opportunity && p.level().getServer().getTickCount() >= nextScan;
        boolean started = job != null && job != previous;
        Craters.Crater claim = started && job instanceof CraterFill ? field(CraterFill.class, job, "crater") : null;
        if (firstJob == null) {
            if (claim == null) return;
            check(claim == blast && OWNER.id().equals(blast.worker), "Expected first lease on the 21-cell blast");
            firstJob = (CraterFill) job;
        }
        // A new child of the same repair is still the same job. A successor can start on the release tick itself.
        if (job == firstJob) return;
        var level = p.level();
        if (released < 0) {
            check(blast.worker == null && !Craters.remembered(level, blast), "First blast still outstanding");
            released = age;
        }
        if (!started && (job != null || !scanned) || decision >= 0 && claim == null) return;
        ArrayDeque<Recovery> reports = field(Salvage.class, tasks.claims().salvage, "reports");
        int tries = field(Recovery.class, report, "retries");
        long retry = field(Recovery.class, report, "retry");
        long now = level.getGameTime() - 1;
        boolean due = ready && reports.contains(report) && !report.expired(now) && now >= retry && (tries < 3 || job == report);
        // Mirror the outside offer gates without taking a lease. Read the real record after any join or expiry.
        boolean waiting = field(Craters.Crater.class, second, "waits");
        var feet = p.blockPosition();
        boolean competing = Craters.remembered(level, second) && second.cells.containsKey(second.center)
                && !waiting && !Craters.interrupted(level, second) && now >= second.retryAt
                && (second.worker == null || claim == second && OWNER.id().equals(second.worker))
                && Math.abs(second.center.getY() - feet.getY()) <= 16 && second.center.atY(feet.getY()).distSqr(feet) <= 48 * 48
                && p.onGround() && Farm.ready(p) && p.getHealth() >= 12 && p.getFoodData().getFoodLevel() >= 10
                && p.getInventory().getFreeSlot() >= 0 && Protection.permits(p, feet);
        Olympus.LOG.info("LAB_STAIR_CHOICE released={} start={} job={} claim={} due={} scanned={} tries={} competing={} pickup={}",
                released, age, job == null ? "idle" : job.skillName(), claim == null ? "-" : claim.center.toShortString(),
                due, scanned, tries, competing, collecting);
        if (!due) return;
        if (claim != null && claim != blast && preempted < 0) preempted = age;
        if (decision < 0) {
            decision = age;
            chosePickup = competing && collecting && scanned;
        }
    }
}
