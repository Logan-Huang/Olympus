package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Synthetic yard edge. Can one pursuer reappear inside the fuse margin twice during recovery? */
public final class CreeperLipProbe implements SiteLab {
    private static final BlockPos BASE = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos TOP = BASE.above(2), CORNER = BASE.offset(-6, -1, -3);
    private static final float HP = 5.25f;
    private static final int SEARCH = 400, FOLLOW = 120, STABLE = 40;
    private final Agent worker = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private SchematicBuild site;
    private Skill work;
    private Object state;
    private CreeperDefense defense;
    private PerchLeap leap;
    private Creeper mob;
    private int ticks, staged, injured, recovering, contact;
    private int targeted, breaking, chosen, airborne, landed, hidden, losses, returns, close, defended, firstReturn;
    private int counters, lit, blast, damage, death, removed, safe;
    private float lastFuse, peak;
    private Vec3 goal;
    private String lastAction = "";
    private boolean tracked, overlap;

    @Override public int limit() { return 1500; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
        } else if (staged == 0) {
            p = SiteStage.player(server, worker);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, BASE);
            staged = ticks;
        } else if (contact > 0) {
            return observe(ticks - contact);
        } else {
            check(ticks - staged < 500, "LIP_SETUP no recovering yard worker, last=" + lastAction);
            if (ticks - staged < 24 || !level.isPositionEntityTicking(CORNER)) return false;
            if (site == null) yard();
            else if (work == null) {
                if (!p.onGround() || !tasks.claims().precinct().near(level, TOP, 1)) return false;
                work = site.member(worker);
                tasks.start(worker, p, job, work, result -> Olympus.LOG.info("LIP_TASK outcome={}", result.status()));
            } else if (injured == 0) {
                check(tasks.assigned(worker, work), "LIP_SETUP no active builder");
                if (field(work.getClass(), work, "body") != p) return false;
                // Setup only, after the worker has actually taken a shift.
                p.setHealth(HP);
                p.getFoodData().setFoodLevel(17);
                injured = ticks;
                Olympus.LOG.info("LIP_WORK at={} task={} due={}", p.position(), work.detail(), site.due());
            } else {
                lastAction = action();
                recovering = held() && lastAction.equals("RECOVER") ? recovering + 1 : 0;
                if (recovering >= 5) encounter();
            }
        }
        return false;
    }

    private void yard() {
        // Dirt apron, two dirt blocks at its east edge and one unpaid post at the far corner.
        var cells = new short[7 * 7 * 3];
        Arrays.fill(cells, 0, 49, (short) 1);
        cells[49 + 27] = cells[98 + 27] = 1;
        cells[49] = 2;
        var model = new SchematicFile.Model("schem", 7, 3, 7,
                List.of("minecraft:air", "minecraft:dirt", "minecraft:spruce_log"), cells, 52, 0, 0, 0, 1);
        var plan = SchematicPlan.analyze("Studio-Site-lip.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, CORNER, List.of(worker), tasks,
                new SchematicArchive(Path.of("creeper-lip.json")), List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        SiteStage.kit(p, Map.of());
        p.snapTo(Vec3.atBottomCenterOf(TOP).add(.2, 0, 0), 90, 0);
        p.connection.resetPosition();
        // Keep random ticks normal. Isolate the 49 exposed dirt cells from the flat world's grass
        // with one flush border outside the yard. -PlabCase=grass retains the original surroundings.
        boolean grass = "grass".equals(System.getProperty("olympus.test.labCase"));
        int grassEdges = 0;
        for (int x = -1; x <= 7; x++) for (int z = -1; z <= 7; z++) {
            var at = CORNER.offset(x, 0, z);
            if (x >= 0 && x < 7 && z >= 0 && z < 7) p.level().setBlock(at, Blocks.DIRT.defaultBlockState(), 2);
            else {
                if (p.level().getBlockState(at).is(Blocks.GRASS_BLOCK)) grassEdges++;
                if (!grass) p.level().setBlock(at, Blocks.COARSE_DIRT.defaultBlockState(), 2);
            }
        }
        Olympus.LOG.info("LIP_YARD originalGrassEdges={} isolated={}", grassEdges, !grass);
        for (int i = 0; i < 2; i++) p.level().setBlock(BASE.above(i), Blocks.DIRT.defaultBlockState(), 2);
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(worker);
        check(state != null, "LIP_SETUP missing reflexes");
        defense = field(state.getClass(), state, "creepers");
        leap = field(CreeperDefense.class, defense, "leap");
    }

    private boolean held() {
        return tasks.current(worker, job) && tasks.job(worker) == work && !tasks.assigned(worker, work)
                && site.working(worker) && tasks.claims().sites().contains(site);
    }

    private String action() { return field(state.getClass(), state, "response").toString(); }

    private int changedDirt(int age) {
        int changed = 0;
        for (var at : BlockPos.betweenClosed(CORNER, CORNER.offset(6, 0, 6)))
            if (changed(at, age)) changed++;
        for (int i = 0; i < 2; i++) if (changed(BASE.above(i), age)) changed++;
        return changed;
    }

    private boolean changed(BlockPos at, int age) {
        var state = p.level().getBlockState(at);
        if (state.is(Blocks.DIRT)) return false;
        Olympus.LOG.info("LIP_CELL age={} at={} expected={} actual={}", age, at.toShortString(),
                Blocks.DIRT.defaultBlockState(), state);
        return true;
    }

    private void encounter() {
        check(changedDirt(0) == 0, "LIP_SETUP yard changed before contact");
        var east = BASE.east();
        var step = new NavigationTerrain(p, true).at(new NavigationRoute.Cell(east.getX(), east.getZ()));
        check(Survival.allowed(worker, p) && TOP.equals(p.blockPosition()) && p.onGround() && p.getHealth() == HP
                && p.getInventory().isEmpty() && p.getArmorValue() == 0 && site.clicks() == 0
                && site.due().getOrDefault("spruce_log", 0) == 1, "LIP_SETUP unexpected builder or completed site");
        check(step.dropClear() && step.level(BASE.getY()) && Protection.canWalk(p, east),
                "LIP_SETUP east landing not visible from " + p.position());
        mob = EntityTypes.CREEPER.create(p.level(), EntitySpawnReason.NATURAL);
        check(mob != null, "LIP_SETUP no creeper");
        mob.getRandom().setSeed(21);
        // Approach from beyond the wounded worker's nine-block alert range. Both paths around
        // the lip stay open. The creeper must acquire and pursue the worker itself.
        mob.snapTo(Vec3.atBottomCenterOf(BASE.west(10)).add(0, 0, .75), -90, 0);
        check(!mob.isNoAi() && CreeperDefense.calm(mob) && p.level().isPositionEntityTicking(mob.blockPosition())
                && p.level().noCollision(mob)
                && p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p),
                "LIP_SETUP no clear initial sight");
        contact = ticks;
        Olympus.LOG.info("LIP_START id={} job={} recover={} hp={} gap={} at={} mob={} yard={}",
                mob.getId(), job, recovering, p.getHealth(), p.distanceTo(mob), p.position(), mob.position(), site.area());
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive() && mob.isAlive()) decision(ticks - contact + 1);
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == p) hurt(source);
            if (entity == mob && source.getDirectEntity() == p) {
                counters++;
                Olympus.LOG.info("LIP_COUNTER age={} id={} taken={} gap={} fuse={}",
                        ticks - contact + 1, mob.getId(), taken, p.distanceTo(mob), mob.getSwelling(1));
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity == p) {
                death = ticks - contact + 1;
                hurt(source);
            }
        });
    }

    private void hurt(DamageSource source) {
        damage = ticks - contact + 1;
        if (source.is(DamageTypeTags.IS_EXPLOSION) && source.getEntity() == mob) blast = damage;
        Olympus.LOG.info("LIP_HURT age={} cause={} same={} hp={} at={}", damage, source.getMsgId(),
                source.getEntity() == mob, p.getHealth(), p.position());
    }

    // Decisions immediately before physics. A clear notification or a missing target alone is not a sight break.
    private void decision(int age) {
        String response = action();
        int now = field(state.getClass(), state, "now");
        Creeper seen = field(CreeperDefense.class, defense, "seen");
        boolean current = seen == mob && (int) field(CreeperDefense.class, defense, "lastSeen") == now;
        boolean active = current && response.equals("CREEPER");
        boolean sight = p.hasLineOfSight(mob);
        boolean focused = mob.getTarget() == p;
        double gap = p.distanceTo(mob);
        if (targeted == 0 && focused) targeted = age;
        if (breaking == 0 && focused && active && (boolean) field(CreeperDefense.class, defense, "breaking")) breaking = age;
        Vec3 landing = field(PerchLeap.class, leap, "landing");
        if (chosen == 0 && active && landing != null) {
            chosen = age;
            goal = landing;
        }
        if (hidden == 0 && landed > 0 && seen == null && !sight && response.equals("RECOVER")
                && p.onGround() && gap < CreeperDefense.BREAK && !mob.isInvisibleTo(p)) {
            hidden = age;
            losses++;
        } else if (hidden > 0 && sight) {
            returns++;
            boolean surprise = gap <= CreeperDefense.FUSE_MARGIN && focused;
            if (surprise) close++;
            if (surprise && active) defended++;
            Olympus.LOG.info("LIP_RETURN age={} id={} count={} blindTicks={} gap={} focused={} seen={} defense={} "
                            + "surprise={} fuse={} at={} mob={}", age, mob.getId(), returns, age - hidden, gap,
                    focused, current, active, surprise, mob.getSwelling(1), p.position(), mob.position());
            hidden = 0;
        }
        // Long-range observation is staggered. Count close surprises on the first clear ray above,
        // but allow the normal scan to confirm a farther pursuer on a subsequent tick.
        if (firstReturn == 0 && returns > 0 && sight && current && focused) firstReturn = age;
        if (!response.equals(lastAction) || tracked != current || age == targeted || age == chosen
                || age == hidden || age == breaking || age % 40 == 0)
            Olympus.LOG.info("LIP_STEP age={} id={} response={} focused={} seen={} sight={} reciprocal={} gap={} "
                            + "fuse={} held={} landing={} at={} mob={}", age, mob.getId(), response, focused, current,
                    sight, mob.hasLineOfSight(p), gap, mob.getSwelling(1), held(), landing, p.position(), mob.position());
        tracked = current;
        lastAction = response;
    }

    private boolean observe(int age) {
        if (mob.isAlive()) {
            overlap |= p.getBoundingBox().intersects(mob.getBoundingBox());
            lastFuse = mob.getSwelling(1);
            peak = Math.max(peak, lastFuse);
            if (lit == 0 && lastFuse > 0) lit = age;
        } else if (removed == 0) {
            removed = age;
            if (mob.getRemovalReason() == Entity.RemovalReason.DISCARDED && lastFuse >= .8f) blast = age;
        }
        if (chosen > 0 && airborne == 0 && !p.onGround()) airborne = age;
        if (airborne > 0 && landed == 0 && p.onGround()) {
            landed = age;
            Olympus.LOG.info("LIP_LANDED age={} at={} goal={} drop={} sight={} hp={}", age, p.position(), goal,
                    TOP.getY() - p.getY(), p.hasLineOfSight(mob), p.getHealth());
            check(BlockPos.containing(goal).equals(BASE.east()) && p.getBlockX() > BASE.getX()
                    && p.getY() == BASE.getY() && !p.isInLiquid(), "LIP_SETUP missed two-down east landing");
        }
        boolean killed = mob.getRemovalReason() == Entity.RemovalReason.KILLED;
        safe = firstReturn > 0 && p.onGround() && action().equals("RECOVER") && (killed
                || mob.isAlive() && CreeperDefense.calm(mob) && p.distanceTo(mob) > CreeperDefense.BREAK) ? safe + 1 : 0;
        // A late first return still gets the full observation and settling time. Later sightings
        // cannot renew the deadline. Without a tracked return the original search ends at 400.
        int deadline = Math.max(SEARCH, firstReturn + FOLLOW + STABLE);
        int follow = firstReturn == 0 ? 0 : age - firstReturn;
        if (age < deadline && p.isAlive() && held() && damage == 0 && blast == 0 && (mob.isAlive() || killed)
                && (safe < STABLE || follow < FOLLOW)) return false;
        int lost = changedDirt(age);
        boolean setup = targeted > 0 && breaking >= targeted && chosen >= breaking && landed > chosen && firstReturn > landed;
        Olympus.LOG.info("LIP_RESULT age={} id={} setup={} targeted={} break={} chosen={} air={} landed={} losses={} "
                        + "returns={} firstTrackedReturn={} close={} repeated={} defended={} counters={} overlap={} lit={} peak={} "
                        + "removedAt={} reason={} blast={} dirtLost={} hurt={} death={} hp={} held={} safe={} follow={} deadline={} at={} mob={}",
                age, mob.getId(), setup, targeted, breaking, chosen, airborne, landed, losses, returns, firstReturn,
                close, close >= 2, defended, counters, overlap, lit, peak, removed, mob.getRemovalReason(), blast, lost,
                damage, death, p.getHealth(), held(), safe, follow, deadline, p.position(), mob.position());
        check(p.isAlive() && damage == 0 && blast == 0 && lost == 0, "LIP_FAILURE injury, explosion or yard damage");
        check(held() && site.clicks() == 0, "LIP_FAILURE lost or changed worker assignment");
        check(setup, "LIP_SETUP no natural pursuit, leap, grounded recovery sight loss and same-ID return");
        check(close == defended, "LIP_FAILURE late response to a close return");
        check(close < 2, "LIP_FAILURE repeated close surprise after recovery");
        check(safe >= STABLE && follow >= FOLLOW, "LIP_UNRESOLVED no sustained separation or short follow-up");
        return true;
    }
}
