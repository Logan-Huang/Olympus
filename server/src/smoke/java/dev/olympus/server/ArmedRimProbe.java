package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable armed, zero-hit encounter. The dry cut and patrol are hypotheses, not a copy of the live bank. */
public final class ArmedRimProbe implements SiteLab {
    private static final BlockPos RIM = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final int GAP = 12, TURN = 11;
    private static final BlockPos SIDE = RIM.north(TURN).west(2);
    private static final int FOLLOW = 320;
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Skeleton bow;
    private Tasks tasks;
    private WatchRound work;
    private Object state;
    private Combat fighter;
    private int ticks, staged, contact, armed, bareTicks, barrier, shots, lowerShots, wounds, hits, death;
    private int run, until, runs, directed, strides, safe, escaped, resumed, nextPost, seenAgain, rematch, incoming;
    private int laterShots, laterWounds, exposed, firstStep;
    private Vec3 before, start;
    private boolean kept, backing, fell, tracking, armedLast;
    private int barred, lostSight, earlySafe, earlyClear;
    private String outcome = "active";
    private double withdrawn;
    private float low = 16;

    @Override public int limit() { return 2000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 14_000);
            command.accept("spawn Atlas");
        } else if (staged == 0) {
            p = SiteStage.player(server, agent);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, RIM);
            staged = ticks;
        } else if (work == null) {
            check(ticks - staged < 500, "RIM_SETUP terrain never ready");
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(RIM.south(GAP + 1))
                    || !level.isPositionEntityTicking(RIM.north(20))) return false;
            // The first arrow moved the guard 1.79 blocks behind the rim in the short lane.
            // Leave the rear open, but keep a straight firing line through those two steps.
            var stone = Blocks.STONE.defaultBlockState();
            for (int z = -2; z <= GAP + 1; z++) {
                for (int y = -6; y <= 2; y++) {
                    level.setBlock(RIM.offset(-1, y, z), stone, 2);
                    level.setBlock(RIM.offset(1, y, z), stone, 2);
                    if (z == GAP + 1) level.setBlock(RIM.offset(0, y, z), stone, 2);
                    else if (z > 0 && y < 0) level.setBlock(RIM.offset(0, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
                if (z > 0) level.setBlock(RIM.south(z).below(7), stone, 2);
            }
            level.setBlock(RIM.south(GAP - 1).below(6), Blocks.NETHER_BRICK_FENCE.defaultBlockState(), 2);
            SiteStage.kit(p, Map.of("stone_sword", 1));
            p.getInventory().setSelectedSlot(0);
            p.setHealth(low);
            p.getFoodData().setFoodLevel(17);
            var back = RIM.north(3);
            work = new WatchRound(tasks.claims(), List.of(), List.of(p.position(),
                    Vec3.atBottomCenterOf(back.west(10)), Vec3.atBottomCenterOf(back.east(10)),
                    Vec3.atBottomCenterOf(back.east(10).north(10)), Vec3.atBottomCenterOf(back.north(10))), 0);
            tasks.start(agent, p, job, work, result -> {
                check(job.equals(result.id()) && agent.equals(result.agent()), "RIM_FAILURE wrong patrol receipt");
                outcome = result.status();
                Olympus.LOG.info("RIM_TASK job={} result={}", job, outcome);
            });
        } else if (contact == 0) {
            check(ticks - staged < 550 && tasks.assigned(agent, work), "RIM_SETUP no active patrol");
            if (post("stop") == 1 && post("looking") > 0) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private void encounter() {
        check(Survival.allowed(agent, p) && p.onGround() && p.blockPosition().equals(RIM) && p.getHealth() == 16
                && p.getArmorValue() == 0 && p.getOffhandItem().isEmpty() && p.getMainHandItem().is(Items.STONE_SWORD)
                && Armory.armed(p), "RIM_SETUP expected an armed, unarmored guard");
        var terrain = new NavigationTerrain(p);
        // Both lateral treads must be visible from the initial post past the longer shoulders.
        for (int i = 1; i <= TURN + 2; i++) {
            var step = i <= TURN ? RIM.north(i) : RIM.north(TURN).west(i - TURN);
            var floor = terrain.at(new NavigationRoute.Cell(step.getX(), step.getZ()));
            check(floor.usable() && floor.level(p.getY()) && Protection.canWalk(p, step), "RIM_SETUP no exit " + step);
        }
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(agent);
        check(state != null, "RIM_SETUP no reflexes");
        fighter = field(state.getClass(), state, "fighter");
        bow = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(bow != null, "RIM_SETUP no skeleton");
        bow.getRandom().setSeed(21);
        bow.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        bow.snapTo(Vec3.atBottomCenterOf(RIM.south(GAP).below(6)), 180, 0);
        bow.setYHeadRot(180);
        check(!bow.isNoAi() && p.level().noCollision(bow) && p.level().addFreshEntity(bow)
                && p.hasLineOfSight(bow) && bow.hasLineOfSight(p) && !inReach(), "RIM_SETUP no clear shot from below");
        var recoil = p.getEyePosition().add(0, 0, -2);
        check(p.level().clip(new ClipContext(recoil, bow.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS, "RIM_SETUP lip still hides bow after two steps");
        var sideEye = Vec3.atBottomCenterOf(SIDE).add(0, p.getEyeY() - p.getY(), 0);
        var ray = p.level().clip(new ClipContext(sideEye, bow.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        check(ray.getType() == HitResult.Type.BLOCK, "RIM_SETUP lateral exit lacks cover");
        bow.setTarget(p);
        contact = ticks;
        listen();
        Olympus.LOG.info("RIM_START job={} id={} at={} mob={} side={} cover={} hp={}",
                job, bow.getId(), p.position(), bow.position(), SIDE, ray.getBlockPos(), low);
    }

    private int post(String name) { return field(WatchRound.class, work, name); }
    private int counter(String name) { return field(Combat.class, fighter, name); }
    private boolean target() { return field(Combat.class, fighter, "target") == bow; }
    private boolean inReach() { return p.isWithinAttackRange(p.getMainHandItem(), bow.getBoundingBox(), 0); }
    private boolean same() { return tasks.current(agent, job) && tasks.job(agent) == work; }
    private boolean below() {
        double height = p.getY() - bow.getY();
        return height >= 5 && height <= 7 && p.position().subtract(bow.position()).horizontalDistance() > 4;
    }

    // Decisions precede level physics. The lab samples their results at the end of each server tick.
    private int age() { return ticks - contact + 1; }

    private void listen() {
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive() && bow.isAlive()) decision(age());
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (!(entity instanceof AbstractArrow arrow) || arrow.getOwner() != bow) return;
            shots++;
            if (escaped > 0) laterShots++;
            if (barrier > 0 && run == 0 && below() && !inReach() && bow.hasLineOfSight(p)) lowerShots++;
            Olympus.LOG.info("RIM_SHOT age={} id={} arrow={} barrier={} lower={} at={} mob={}",
                    age(), bow.getId(), arrow.getId(), barrier, lowerShots, p.position(), bow.position());
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == bow && source.getDirectEntity() == p) hits++;
            if (entity == p && source.getEntity() == bow && source.getDirectEntity() instanceof AbstractArrow arrow) {
                wounds++;
                if (escaped > 0) laterWounds++;
                Olympus.LOG.info("RIM_WOUND age={} id={} arrow={} hp={} at={}", age(), bow.getId(), arrow.getId(),
                        p.getHealth(), p.position());
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity != p) return;
            death = age();
            Olympus.LOG.info("RIM_DEATH age={} cause={} sameShooter={}", death, source.getMsgId(), source.getEntity() == bow);
        });
    }

    private void decision(int age) {
        before = p.position();
        int now = field(state.getClass(), state, "now");
        String action = field(state.getClass(), state, "response").toString();
        String plan = field(Combat.class, fighter, "plan").toString();
        boolean paused = same() && !tasks.assigned(agent, work);
        boolean current = counter("clock") == now;
        boolean watching = current && target();
        if (watching && plan.equals("BARE")) bareTicks++;
        boolean armedNow = watching && paused && plan.equals("FIGHT") && p.getMainHandItem().is(Items.STONE_SWORD);
        if (armedNow) {
            if (armed == 0) armed = age;
            if (barrier == 0 && counter("archerRetry") == now + 10 && counter("hits") == 0
                    && p.onGround() && bow.onGround() && below() && !inReach()
                    && p.hasLineOfSight(bow) && bow.hasLineOfSight(p)) barrier = age;
        }
        IncomingShot shot = field(Combat.class, fighter, "incoming");
        if (current && !watching && shot != null && shot.body().getOwner() == bow) incoming++;
        // A route retry alone doesn't establish an unreachable fight. Check the first
        // same-ID exclusion and the stalled approach independently of the run request.
        if (current && !watching && armedLast && barrier > 0 && barred == 0 && below()
                && counter("unreached") == bow.getId() && counter("leaveUntil") == now + 300
                && now - counter("nearestAt") > 70 && hits == 0 && counter("hits") == 0) {
            barred = age;
            Olympus.LOG.info("RIM_BARRED age={} id={} stalled={} until={} at={}", age, bow.getId(),
                    now - counter("nearestAt"), counter("leaveUntil"), before);
        }
        if (tracking && !watching && barred == 0 && lostSight == 0 && !p.hasLineOfSight(bow)) lostSight = age;
        boolean requested = current && counter("awaySince") == now && counter("unreached") == bow.getId()
                && counter("leaveUntil") > now;
        if (requested) {
            runs++;
            if (run == 0) {
                run = age;
                start = before;
                until = counter("leaveUntil");
                kept = paused && !watching && action.equals("FIGHT") && counter("awayUntil") > now;
            }
        }
        if (watching && !tracking && run > 0 && rematch == 0) rematch = age;
        var pack = Survival.inputs(p);
        float forward = field(EntityPlayerActionPack.class, pack, "forward");
        float strafe = field(EntityPlayerActionPack.class, pack, "strafing");
        var input = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
        backing = run > 0 && paused && !watching && p.onGround() && p.hurtTime == 0 && input.z < -.2;
        if (backing) directed++;
        if (watching != tracking || barrier == age || armed == age || requested || age % 60 == 0)
            Olympus.LOG.info("RIM_STEP age={} clock={} id={} action={} plan={} target={} paused={} barrier={} request={} "
                            + "until={} active={} blocked={} keysZ={} hp={} at={} mob={}", age, now, bow.getId(), action, plan,
                    watching, paused, barrier, requested, until, counter("awayUntil"), counter("awayRetry"), input.z,
                    p.getHealth(), before, bow.position());
        tracking = watching;
        armedLast = armedNow;
    }

    private boolean observe(int age) {
        boolean alive = death == 0 && p.isAlive() && bow.isAlive() && !bow.isRemoved();
        boolean finished = outcome.equals("succeeded") && !tasks.busy(agent);
        low = Math.min(low, p.getHealth());
        fell |= p.getY() < RIM.getY() - .5 || p.isInLiquid();
        if (alive && lostSight > 0 && barred == 0 && run == 0) {
            earlySafe = !target() && !p.hasLineOfSight(bow) && !bow.hasLineOfSight(p) && p.onGround()
                    && !p.isInLiquid() && p.hurtTime == 0 ? earlySafe + 1 : 0;
            if (earlySafe >= 10 && earlyClear == 0) earlyClear = age;
        }
        if (alive && (same() || finished) && run > 0) {
            if (backing && p.hurtTime == 0 && before.z - p.getZ() > .03) {
                if (strides++ == 0) firstStep = age;
                withdrawn += before.z - p.getZ();
            }
            boolean visible = p.hasLineOfSight(bow) || bow.hasLineOfSight(p);
            if (escaped > 0 && visible && p.distanceTo(bow) <= CombatPlan.ARCHER_RANGE) {
                exposed++;
                if (seenAgain == 0) seenAgain = age;
            }
            safe = !visible && !target() && strides >= 2 && withdrawn >= 1 && start.z - p.getZ() >= 2 && p.onGround()
                    && !p.isInLiquid() && p.hurtTime == 0 ? safe + 1 : 0;
            if (escaped == 0 && safe >= 10) {
                escaped = age;
                Olympus.LOG.info("RIM_SAFE age={} id={} from={} at={} strides={} hp={}", age, bow.getId(),
                        start, p.position(), strides, p.getHealth());
            }
            if (tasks.assigned(agent, work)) {
                if (resumed == 0) resumed = age;
                if (escaped > 0 && nextPost == 0 && post("stop") >= 2 && post("looking") > 0 && post("misses") == 0)
                    nextPost = age;
            }
        }
        if (alive && (same() || finished && escaped > 0) && !fell && age < 1000
                && (escaped == 0 || age - escaped < FOLLOW)) return false;
        boolean setup = armed > 0 && barrier >= armed && lowerShots > 0 && barred > barrier;
        Olympus.LOG.info("RIM_RESULT age={} job={} same={} outcome={} lostSight={} earlyClear={} id={} setup={} armed={} bare={} barrier={} shots={} lower={} "
                        + "hits={} wounds={} low={} death={} fell={} run={} barred={} kept={} runs={} keys={} firstStep={} strides={} moved={} "
                        + "escaped={} followed={} resumed={} nextPost={} seenAgain={} exposed={} rematch={} laterShots={} "
                        + "laterWounds={} incomingNoTarget={} safe={} at={} mob={}",
                age, job, same(), outcome, lostSight, earlyClear, bow.getId(), setup, armed, bareTicks, barrier, shots, lowerShots, hits, wounds, low,
                death, fell, run, barred, kept, runs, directed, firstStep, strides, withdrawn, escaped, escaped == 0 ? 0 : age - escaped,
                resumed, nextPost, seenAgain, exposed, rematch, laterShots, laterWounds, incoming, safe, p.position(), bow.position());
        check(death == 0 && p.isAlive() && low > 0, "RIM_FAILURE guard died");
        check(!fell, "RIM_FAILURE lost footing");
        check(same() || finished, "RIM_FAILURE patrol abandoned or replaced, outcome=" + outcome);
        check(alive, "RIM_FAILURE lost shooter");
        check(setup, earlyClear > 0 && barred == 0 ? "RIM_SETUP early cover before unreachable, patrol=" + outcome
                : "RIM_SETUP missed armed unreachable decision or lower shot");
        check(run == barred && kept, "RIM_FAILURE no retained zero-hit run from the armed approach");
        check(hits == 0 && bareTicks == 0, "RIM_FAILURE unexpected melee hit or bare engagement");
        check(escaped > run && age - escaped >= FOLLOW && safe >= 10, "RIM_FAILURE no lasting physical escape");
        check(resumed > run && nextPost > 0 && (tasks.assigned(agent, work) || finished), "RIM_FAILURE patrol did not progress");
        check(rematch == 0 && laterWounds == 0, "RIM_FAILURE renewed fight or damage from same shooter");
        return true;
    }
}
