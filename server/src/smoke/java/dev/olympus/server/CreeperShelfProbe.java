package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable counter and withdrawal experiment. The shelf and stair load are hypothetical.
 * The open control lets Navigator leave immediately. -PlabCase=notch requires the stalled-run fallback. */
public final class CreeperShelfProbe implements SiteLab {
    private static final String SCENE = System.getProperty("olympus.test.labCase", "open");
    private static final boolean NOTCH = SCENE.equals("notch");
    private static final BlockPos TOP = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final int LOAD = 19;
    private static final int END = 140, STABLE = 10;
    private final Agent worker = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private Tasks tasks;
    private Gather work;
    private EntityPlayerMPFake p;
    private Creeper mob;
    private Object state;
    private CreeperDefense defense;
    private FightGround ground;
    private int ticks, staged, contact, paused, hit, lastHit, unexpected, halt, run, strides, airborne;
    private int shelf, beyond, below, side, safe, fall, blast, wound, overlap, removed;
    private String death = "none";
    private Vec3 before, velocity, keys;
    private Vec3 firstGoal, lastMark;
    private int markedAt;
    private boolean grounded, fallback;
    private boolean pursuing, screened;
    private int lost, refuge;
    private int sampled, lastRun, towardLip, airToward, impulse;
    private double maxFall;

    @Override public int limit() { return 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            check(NOTCH || SCENE.equals("open"), "Use open or notch");
            server.setDifficulty(Difficulty.NORMAL, true);
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            command.accept("spawn Atlas");
        } else if (staged == 0) {
            p = SiteStage.player(server, worker);
            if (p == null || !p.onGround()) return false;
            command.accept("mode Atlas manual");
            command.accept("combat Atlas true");
            tasks = StockProbe.tasks();
            SiteStage.put(p, TOP);
            SiteStage.kit(p, Map.of("cobbled_deepslate_stairs", LOAD));
            p.getInventory().setSelectedSlot(1);
            p.getFoodData().setFoodLevel(17);
            staged = ticks;
        } else if (work == null) {
            check(ticks - staged < 500, "Shelf chunk not ready");
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(TOP)) return false;
            // Flat ground to the south. One step down north and to either side, then a dry
            // eight-block drop north of the shelf. Both shoulders open onto solid ground.
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 0; z++) {
                if (x == 0 && z == 0) continue;
                int depth = z < -1 && Math.abs(x) <= 3 ? 9 : 1;
                for (int dy = 1; dy <= depth; dy++)
                    level.setBlock(TOP.offset(x, -dy, z), Blocks.AIR.defaultBlockState(), 2);
            }
            // The control's 80-degree turn crosses one of these two columns. Preserve
            // the first step on each side and the entire lower row around both posts.
            if (NOTCH) for (int x : new int[]{-2, 2}) for (int y = -1; y <= 1; y++)
                level.setBlock(TOP.offset(x, y, 0), Blocks.STONE.defaultBlockState(), 2);
            work = new Gather(tasks.claims(), 46, null, 24).ofWood("spruce").forCrew();
            tasks.start(worker, p, job, work, result -> Olympus.LOG.info("SHELF_TASK result={}", result.status()));
        } else if (contact == 0) {
            check(ticks - staged < 550 && tasks.assigned(worker, work), "No working scout");
            if ((int) field(Gather.class, work, "ticks") > 0) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private void encounter() {
        check(Survival.allowed(worker, p) && p.onGround() && TOP.equals(p.blockPosition())
                && p.getArmorValue() == 0 && !Armory.armed(p) && p.getMainHandItem().isEmpty()
                && p.getOffhandItem().isEmpty() && cargo() == LOAD && p.getAttackStrengthScale(0) >= 1,
                "Expected a charged bare hand and an unarmored worker carrying stairs");
        var terrain = new NavigationTerrain(p).lavaMargin();
        for (var cell : new BlockPos[]{TOP.north(), TOP.east(), TOP.west()}) {
            var floor = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            check(floor.level(TOP.getY() - 1) && Protection.canWalk(p, cell), "No witnessed step at " + cell);
        }
        for (int x = -4; x <= 4; x++) {
            var step = TOP.offset(x, -1, -1);
            check(p.level().getBlockState(step.below()).isCollisionShapeFullBlock(p.level(), step.below())
                    && p.level().getBlockState(step).isAir()
                    && p.level().getBlockState(step.above()).isAir(), "Blocked shelf exit " + step);
            if (Math.abs(x) == 2)
                check(p.level().getBlockState(TOP.offset(x, 1, 0)).is(Blocks.STONE) == NOTCH, "Wrong post setup");
        }
        var pit = TOP.north(2);
        check(!terrain.at(new NavigationRoute.Cell(pit.getX(), pit.getZ())).usable()
                && p.level().getBlockState(pit.below(9)).isAir()
                && p.level().getBlockState(pit.below(10)).is(Blocks.STONE), "Wrong second lip");
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(worker);
        check(state != null, "Missing worker reflexes");
        defense = field(state.getClass(), state, "creepers");
        ground = field(CreeperDefense.class, defense, "ground");

        // Stage the injury only after real work has started. A critically hurt worker cannot start gathering.
        p.setHealth(2);
        p.setYRot(0);
        p.setYHeadRot(0);
        p.setXRot(0);
        mob = EntityTypes.CREEPER.create(p.level(), EntitySpawnReason.EVENT);
        check(mob != null, "No creeper");
        mob.snapTo(p.position().add(0, 0, 3.02), 180, 0);
        check(!mob.isNoAi() && CreeperDefense.calm(mob) && p.level().noCollision(mob)
                && p.level().addFreshEntity(mob) && p.hasLineOfSight(mob) && mob.hasLineOfSight(p), "Bad contact");
        mob.setTarget(p);
        contact = ticks;
        listen();
        Olympus.LOG.info("SHELF_START scene={} at={} hp={} mob={} gap={} work={} load={}",
                SCENE, p.position(), p.getHealth(), mob.getId(), p.distanceTo(mob), work.detail(), cargo());
    }

    private int cargo() { return p.getInventory().countItem(Items.COBBLED_DEEPSLATE_STAIRS); }

    // The lab advances at END_SERVER_TICK. The manager chooses inputs at START_SERVER_TICK.
    private int age() { return ticks - contact + 1; }

    private void listen() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (blocked || taken <= 0) return;
            if (entity == p) hurt(source);
            if (entity != mob || source.getDirectEntity() != p) return;
            lastHit = age();
            if (!p.getMainHandItem().isEmpty() || !p.isWithinAttackRange(p.getMainHandItem(), mob.getBoundingBox(), 0)
                    || !p.hasLineOfSight(mob) || !response().equals("CREEPER")) unexpected++;
            else if (hit == 0) hit = age();
            Olympus.LOG.info("SHELF_COUNTER age={} at={} gap={} fuse={} hp={} taken={} unexpected={}",
                    age(), p.position(), p.distanceTo(mob), mob.getSwelling(1), p.getHealth(), taken, unexpected);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity == p) {
                death = source.getMsgId();
                hurt(source);
            }
        });
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive()) decision(age());
        });
    }

    private void hurt(DamageSource source) {
        if (source.is(DamageTypes.FALL)) fall = age();
        else if (source.is(DamageTypeTags.IS_EXPLOSION)) blast = age();
        else wound = age();
        Olympus.LOG.info("SHELF_HURT age={} cause={} death={} at={} motion={} fallDistance={}",
                age(), source.getMsgId(), death, p.position(), p.getDeltaMovement(), p.fallDistance);
    }

    private String response() { return field(state.getClass(), state, "response").toString(); }

    // Sample decisions only. Calling halted, room or run from the probe would change the behavior.
    private void decision(int age) {
        sampled = age;
        before = p.position();
        velocity = p.getDeltaMovement();
        grounded = p.onGround();
        proximity(age);
        var input = Survival.inputs(p);
        float forward = field(EntityPlayerActionPack.class, input, "forward");
        float strafe = field(EntityPlayerActionPack.class, input, "strafing");
        keys = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
        int now = field(state.getClass(), state, "now");
        int detour = field(FightGround.class, ground, "detour");
        int surveyed = field(FightGround.class, ground, "at");
        int heading = ground.heading();
        Vec3 escape = field(CreeperDefense.class, defense, "escape");
        boolean breaking = field(CreeperDefense.class, defense, "breaking");
        Creeper seen = field(CreeperDefense.class, defense, "seen");
        int lastSeen = field(CreeperDefense.class, defense, "lastSeen");
        boolean active = response().equals("CREEPER") && seen == mob && lastSeen == now;
        if (NOTCH) {
            // Observe the actual break -> lost transition. The old heading and detail can outlive it.
            if (seen != null) lost = 0;
            else if (pursuing && !breaking && lastSeen == now - 1 && strides > 0 && obscured()) {
                lost = age;
                Olympus.LOG.info("SHELF_LOST age={} mob={} gap={} lastRun={} at={}",
                        lost, mob.getId(), p.distanceTo(mob), lastRun, before);
            }
            pursuing = active && breaking;
            screened = lost > 0 && response().equals("RECOVER") && sheltered();
        }
        if (active && !tasks.assigned(worker, work) && tasks.current(worker, job) && paused == 0) paused = age;
        if (active && detour > now && halt == 0) halt = age;
        if (active && breaking && firstGoal == null && escape != null) firstGoal = escape;
        int stamp = field(FightGround.class, ground, "markedAt");
        if (active && stamp != markedAt) {
            Vec3 mark = field(FightGround.class, ground, "mark");
            Olympus.LOG.info("SHELF_MARK age={} interval={} movement={} detour={} firstGoal={}", age,
                    lastMark == null ? 0 : stamp - markedAt, lastMark == null ? 0 : mark.subtract(lastMark).horizontalDistance(),
                    detour > now, firstGoal);
            lastMark = mark;
            markedAt = stamp;
        }

        // A live detour alone is insufficient. A successful run clears the escape goal, keeps
        // the break detail and sets exactly this heading. A blocked run falls through to give().
        fallback = active && breaking && now < detour && escape == null && lastHit != age
                && defense.detail().equals("breaking away from a creeper") && heading >= 0
                && keys.x * Footwork.x(heading) + keys.z * Footwork.z(heading) > .99;
        if (fallback) {
            if (run == 0) run = age;
            lastRun = age;
            if (!grounded) airborne++;
        }
        if (age <= 40 || fallback || !grounded || age % 20 == 0) {
            double[] room = field(FightGround.class, ground, "room");
            Olympus.LOG.info("SHELF_STEP age={} action={} detail={} gap={} fuse={} detourLeft={} goal={} run={} "
                            + "heading={} surveyAge={} room={} brink={} feet={} grounded={} keys={} velocity={}",
                    age, response(), defense.detail(), p.distanceTo(mob), mob.getSwelling(1), detour - now,
                    escape, fallback, heading, now - surveyed, heading < 0 ? -1 : room[heading],
                    heading < 0 ? -1 : ground.brink()[heading], before, grounded, keys, velocity);
        }
    }

    // Treat even possible body contact conservatively. A disappearing creeper alone does not prove a blast.
    private void proximity(int age) {
        if (removed == 0 && mob.isRemoved()) removed = age;
        if (overlap == 0 && mob.isAlive() && mob.getBoundingBox().inflate(.25).intersects(p.getBoundingBox())) overlap = age;
    }

    private boolean obscured() {
        return mob.isAlive() && !mob.isRemoved() && mob.level() == p.level() && p.distanceTo(mob) < CreeperDefense.BREAK
                && NavigationTerrain.loaded(p.level(), p.blockPosition(), mob.blockPosition())
                && !mob.isInvisibleTo(p) && !p.hasLineOfSight(mob);
    }

    private boolean sheltered() {
        return obscured() && !mob.hasLineOfSight(p) && CreeperDefense.calm(mob);
    }

    // Require an uninterrupted interval ending at the observation deadline, including both
    // ends of each physics tick. A landing, a slide or a momentary sight break earns nothing.
    private void refuge(int age, boolean same, int x, int z, Vec3 step) {
        var floor = p.blockPosition().below();
        boolean still = grounded && p.onGround() && keys.lengthSqr() == 0 && !p.isSprinting()
                && step.lengthSqr() < 1e-12 && velocity.horizontalDistanceSqr() < 1e-12
                && p.getDeltaMovement().horizontalDistanceSqr() < 1e-12;
        boolean solid = z == -1 && x <= 3 && p.getY() == TOP.getY() - 1 && beyond == 0 && below == 0
                && Sight.sees(p, floor) && p.level().getBlockState(floor).isCollisionShapeFullBlock(p.level(), floor);
        boolean safeHere = screened && still && solid && sheltered() && p.isAlive() && p.getHealth() == 2
                && same && !tasks.assigned(worker, work) && cargo() == LOAD;
        int prior = refuge;
        refuge = safeHere ? refuge + 1 : 0;
        if (age == END || refuge == 1 || refuge == STABLE || prior > 0 && refuge == 0)
            Olympus.LOG.info("SHELF_REFUGE age={} lost={} from={} consecutive={} action={} solid={} still={} keys={} "
                            + "screenedBefore={} workerSees={} mobSees={} calm={} gap={} floor={}",
                    age, lost, refuge == 0 ? 0 : age - refuge + 1, refuge, response(), solid, still, keys,
                    screened, p.hasLineOfSight(mob), mob.hasLineOfSight(p), CreeperDefense.calm(mob), p.distanceTo(mob), floor);
    }

    private boolean observe(int age) {
        check(sampled == age, "No pre-movement observation at " + age);
        proximity(age);
        var step = p.position().subtract(before);
        // Contact can move a body without costing health. Also flag an outsized horizontal
        // acceleration on a non-jumping tick, without treating it as proof of a shove.
        if (impulse == 0 && step.y <= 0 && step.horizontalDistance() > velocity.horizontalDistance() + .18)
            impulse = age;
        int x = Math.abs(p.getBlockX() - TOP.getX()), z = p.getBlockZ() - TOP.getZ();
        boolean pit = x <= 3 && z <= -2 && z >= -6;
        if (fallback && step.dot(keys) > .025) {
            strides++;
            // Keep the approach to the first lip crossing. Later inputs deep in the cut cannot cause it.
            if (beyond == 0 && x <= 3 && (z == -1 || pit) && keys.z < -.2 && step.z < -.025) {
                towardLip = age;
                if (!grounded) airToward = age;
            }
        }
        if (shelf == 0 && z == -1 && x <= 3) shelf = age;
        if (beyond == 0 && pit) beyond = age;
        if (below == 0 && pit && p.getY() < TOP.getY() - 1.01) below = age;
        if (side == 0 && x >= 4 && p.onGround()) side = age;
        maxFall = Math.max(maxFall, p.fallDistance);
        boolean same = tasks.current(worker, job) && tasks.job(worker) == work;
        safe = x >= 4 && p.onGround() && p.getY() >= TOP.getY() - 1 && p.isAlive() ? safe + 1 : 0;
        if (NOTCH) refuge(age, same, x, z, step);
        if (age <= 40 || fallback || !p.onGround() || below == age || age % 20 == 0)
            Olympus.LOG.info("SHELF_MOVE age={} at={} step={} velocity={} grounded={} fallDistance={} hp={} overlap={} removed={}",
                    age, p.position(), step, p.getDeltaMovement(), p.onGround(), p.fallDistance, p.getHealth(), overlap, removed);
        if (age < END && safe < STABLE && same && p.isAlive() && death.equals("none")) return false;

        String outcome = outcome();
        Olympus.LOG.info("SHELF_RESULT scene={} age={} outcome={} paused={} counter={} otherHits={} halt={} run={} lastRun={} "
                        + "strides={} airRun={} towardLip={} airToward={} shelf={} beyond={} below={} side={} safe={} "
                        + "lost={} refuge={} overlap={} impulse={} removed={} "
                        + "blast={} wound={} fall={} maxFall={} death={} hp={} load={} same={} at={}",
                SCENE, age, outcome, paused, hit, unexpected, halt, run, lastRun, strides, airborne, towardLip, airToward, shelf,
                beyond, below, side, safe, lost, refuge, overlap, impulse, removed, blast, wound, fall, maxFall, death, p.getHealth(),
                cargo(), same, p.position());
        check(paused > 0 && hit > 0 && unexpected == 0, "Missing genuine close counter on duty, see SHELF_RESULT");
        check(below == 0 && fall == 0 && p.isAlive() && p.getHealth() == 2 && death.equals("none") && same && cargo() == LOAD,
                "Fell, changed health or lost the assignment or load, see SHELF_RESULT");
        if (!NOTCH) {
            check(outcome.equals("open_lane_exit"), "Open control missed ordinary lateral exit, see SHELF_RESULT");
            return true;
        }
        check(halt > hit && run >= halt && strides > 0, "No post-counter fallback stride, see SHELF_RESULT");
        check(outcome.equals("side_exit") || outcome.equals("early_side_exit") || outcome.equals("shelf_refuge"),
                "No clean grounded exit or stable shelf refuge, see SHELF_RESULT");
        return true;
    }

    private String outcome() {
        if (blast > 0) return "blast";
        if (wound > 0 || overlap > 0 || impulse > 0 || removed > 0) return "possible_external";
        if (paused == 0 || hit == 0 || unexpected > 0) return "missed_trigger";
        if (!NOTCH) {
            if (below > 0 || fall > 0) return "fall_unresolved";
            var origin = Vec3.atBottomCenterOf(TOP);
            boolean lateral = firstGoal != null && Math.abs(firstGoal.x - origin.x) > Math.abs(firstGoal.z - origin.z)
                    && (firstGoal.x - origin.x) * (p.getX() - origin.x) > 0;
            return lateral && halt == 0 && run == 0 && shelf == 0 && beyond == 0 && safe >= STABLE
                    ? "open_lane_exit" : "missed_control";
        }
        if (halt <= hit || run < halt || strides == 0) return "missed_trigger";
        if (below > 0 && fall >= below && shelf > 0 && shelf <= airToward && beyond >= airToward
                && beyond - airToward <= 1 && below - beyond <= 5) return "fall_after_lip_input";
        if (below > 0 || fall > 0) return "fall_unresolved";
        if (ticks - contact == END && lost > lastRun && refuge >= STABLE) return "shelf_refuge";
        if (safe < STABLE) return "unresolved";
        return airToward > 0 ? "side_exit" : "early_side_exit";
    }
}
