package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable last leg of an empty expedition. Same lane as ArcherBoundaryProbe woundedSite,
 * with the registered construction worker and MaterialTrip owning the actual replacement walks. */
public final class SiteArcherReturnProbe implements SiteLab {
    private static final BlockPos TURN = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos HOME = TURN.north(36), CORNER = HOME.offset(-4, -2, -4);
    private static final Vec3 GOAL = Vec3.atBottomCenterOf(HOME);
    private static final int RANGE = CombatPlan.ARCHER_RANGE;
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Tasks tasks;
    private SchematicArchive archive;
    private SchematicBuild yard;
    private Skill worker;
    private MaterialTrip trip;
    private Walk walk;
    private Tasks.Completion end;
    private Skeleton bow;
    private Combat combat;
    private Object state;
    private int ticks, staged, contact, crossing, releases, replacements, strides, safe, reentries, voluntary;
    private int aim, draw, shots, priorTicks;
    private float low = 8.5f;
    private Vec3 feet, mob, lastSight;
    private boolean released, walking, fleeing, exposed;
    private double keysIn, maxShift;

    @Override public int limit() { return 1600; }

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
            SiteStage.put(p, HOME);
            staged = ticks;
        } else if (trip == null) {
            check(ticks < 450, "BACK_SETUP terrain unavailable");
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(TURN)
                    || !level.isPositionEntityTicking(TURN.east(12).north(22))) return false;
            stageTrip();
        } else if (contact == 0) {
            check(ticks < 600 && retained() && ownsTrip(), "BACK_SETUP lost expedition " + end + " " + trip.detail());
            if (p.onGround() && TURN.getZ() + .5 - p.getZ() >= 2) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    // Setup only. Stage an existing empty assignment at its real departure, then the injured scout
    // at the last landing. No return flag, turn, trail entries, walk, misses or receipts are injected.
    private void stageTrip() {
        check(HOME.equals(p.blockPosition()) && tasks.claims().sites().isEmpty(), "BACK_SETUP wrong yard");
        SiteStage.kit(p, Map.of());
        for (int i = 8; i <= 15; i++) for (int y = 0; y < 3; y++)
            p.level().setBlock(TURN.north(i).west(4).above(y), Blocks.STONE.defaultBlockState(), 2);
        var cells = new short[9 * 9 * 3];
        Arrays.fill(cells, 162, 171, (short) 1);
        var model = new SchematicFile.Model("schem", 9, 3, 9, List.of("minecraft:air", "minecraft:spruce_log"),
                cells, 9, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-archer-return.schem", model, List.of(), Map.of());
        archive = new SchematicArchive(Path.of("site-archer-return.json"));
        yard = new SchematicBuild(plan, CORNER, List.of(agent), tasks, archive, List.of(), null);
        tasks.claims().reserveYard(yard, yard.area());
        worker = yard.member(agent);
        // Initialize the yard's ordinary sight at home. A far-away Worker skips pump until it is near again.
        try {
            var pump = SchematicBuild.class.getDeclaredMethod("pump", EntityPlayerMPFake.class);
            pump.setAccessible(true);
            pump.invoke(yard, p);
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 9, CORNER, CORNER.offset(9, 3, 9),
                    15 ^ (1 << Direction.SOUTH.get2DDataValue()));
            for (var name : List.of("expedition", "child")) {
                var slot = worker.getClass().getDeclaredField(name);
                slot.setAccessible(true);
                check(slot.get(worker) == null, "BACK_SETUP busy owner");
                slot.set(worker, trip);
            }
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
        check(yard.atSiteFloor(HOME) && HOME.equals(yard.arrival(HOME)) && unpaid() && ownsTrip()
                && !trip.homebound() && List.of(HOME).equals(field(MaterialTrip.class, trip, "path")),
                "BACK_SETUP missing registered home " + yard.due());
        SiteStage.put(p, TURN);
        p.setHealth(8.5f);
        p.getFoodData().setFoodLevel(11);
        tasks.start(agent, p, job, worker, result -> end = result);
    }

    private boolean retained() {
        return end == null && tasks.current(agent, job) && tasks.job(agent) == worker && yard.working(agent);
    }

    private boolean ownsTrip() {
        return field(worker.getClass(), worker, "child") == trip && field(worker.getClass(), worker, "expedition") == trip
                && field(MaterialTrip.class, trip, "site") == yard;
    }

    private boolean unpaid() {
        return MaterialTrip.timberSite(tasks.claims(), CORNER) == yard && yard.verified() == 0 && yard.clicks() == 0
                && yard.due().getOrDefault("spruce_log", 0) == 9 && p.getInventory().countItem(Items.SPRUCE_LOG) == 0;
    }

    private Walk back() {
        Skill child = field(MaterialTrip.class, trip, "child");
        if (child == null) return null;
        check(child instanceof Walk && trip.homebound() && "BACK".equals(field(MaterialTrip.class, trip, "step").toString())
                && GOAL.equals(field(Walk.class, child, "goal")) && (double) field(Walk.class, child, "radius") == 2.5,
                "BACK_FAILURE unexpected return leg " + child.detail());
        return (Walk) child;
    }

    private void encounter() {
        walk = back();
        check(walk != null && tasks.assigned(agent, worker) && Survival.allowed(agent, p) && p.getHealth() == 8.5f
                && p.getFoodData().getFoodLevel() == 11 && p.getInventory().isEmpty() && !Armory.armed(p)
                && p.getArmorValue() == 0 && unpaid(), "BACK_SETUP expected an empty registered BACK");
        var terrain = new NavigationTerrain(p);
        var cover = TURN.north(8).west(6);
        for (int i = 0; i <= 7; i++) {
            var step = i == 7 ? cover : TURN.north(7).west(i);
            var tread = terrain.at(new NavigationRoute.Cell(step.getX(), step.getZ()));
            check(tread.usable() && tread.level(p.getY()) && Protection.canWalk(p, step), "BACK_SETUP blocked flank");
        }
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(agent);
        combat = field(state.getClass(), state, "fighter");
        bow = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(bow != null, "BACK_SETUP no skeleton");
        bow.getRandom().setSeed(21);
        bow.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        bow.snapTo(p.position().add(12, 0, -20), 90, 0);
        check(!bow.isNoAi() && p.level().isPositionEntityTicking(bow.blockPosition()) && p.level().noCollision(bow)
                && p.level().addFreshEntity(bow) && p.hasLineOfSight(bow) && bow.hasLineOfSight(p)
                && bow.getTarget() == null && p.distanceTo(bow) > RANGE && bow.position().distanceTo(GOAL) > RANGE + 2,
                "BACK_SETUP no distant open approach or goal already exposed");
        var eye = Vec3.atBottomCenterOf(cover).add(0, p.getEyeY() - p.getY(), 0);
        var ray = p.level().clip(new ClipContext(eye, bow.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p));
        check(ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().getX() == TURN.getX() - 4,
                "BACK_SETUP missing cover");
        contact = ticks;
        Olympus.LOG.info("BACK_START job={} owner={} site={} step=BACK at={} goal={} shooter={} mob={} goalGap={} due={}",
                job, worker.skillName(), yard.corner(), p.position(), GOAL, bow.getId(), bow.position(),
                bow.position().distanceTo(GOAL), yard.due());
        // End of setup. Read after the manager acts, then follow both bodies through normal physics.
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive() && bow.isAlive()) decision(ticks - contact + 1);
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof AbstractArrow arrow && arrow.getOwner() == bow) shots++;
        });
    }

    private void attention(int age) {
        if (aim == 0 && bow.getTarget() == p) aim = age;
        if (draw == 0 && bow.isUsingItem() && bow.getUseItem().is(Items.BOW)) draw = age;
    }

    private void decision(int age) {
        feet = p.position();
        mob = bow.position();
        attention(age);
        int now = field(state.getClass(), state, "now");
        boolean current = (int) field(Combat.class, combat, "clock") == now;
        String action = field(state.getClass(), state, "response").toString();
        boolean assigned = retained() && tasks.assigned(agent, worker);
        var child = back();
        var input = Survival.inputs(p);
        float forward = field(EntityPlayerActionPack.class, input, "forward");
        float strafe = field(EntityPlayerActionPack.class, input, "strafing");
        var keys = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
        keysIn = keys.dot(mob.subtract(feet).horizontal().normalize());
        fleeing = !assigned && current && (int) field(Combat.class, combat, "awayUntil") > now
                && action.equals("FIGHT") && keysIn < -.2 && p.hurtTime == 0;
        if (current && (int) field(Combat.class, combat, "awaySince") == now && !released && ownsTrip()) {
            check(!assigned && child == null && p.hasLineOfSight(bow), "BACK_FAILURE no witnessed release");
            released = true;
            releases++;
            lastSight = mob;
            maxShift = 0;
            Olympus.LOG.info("BACK_YIELD age={} n={} job={} shooter={} action={} at={} source={} gap={} aim={} draw={}",
                    age, releases, job, bow.getId(), action, feet, mob, feet.distanceTo(mob), aim, draw);
        }
        if (assigned && ownsTrip() && child != null && released) {
            check(child != walk, "BACK_FAILURE resumed the released walk");
            walk = child;
            priorTicks = 0;
            released = false;
            replacements++;
            Olympus.LOG.info("BACK_REPLACED age={} n={} job={} sameTrip=true at={} goal={} gap={} goalGap={} shift={}",
                    age, replacements, job, feet, GOAL, feet.distanceTo(mob), mob.distanceTo(GOAL), mob.distanceTo(lastSight));
        }
        int progress = field(Walk.class, walk, "ticks");
        walking = assigned && ownsTrip() && child == walk && progress > priorTicks && p.hurtTime == 0
                && p.onGround() && action.equals("NONE") && keysIn > .01;
        priorTicks = progress;
    }

    private void movement(int age) {
        attention(age);
        double before = feet.distanceTo(mob), workerOnly = p.position().distanceTo(mob);
        double gap = p.position().distanceTo(bow.position()), goalGap = GOAL.distanceTo(bow.position());
        if (lastSight != null) maxShift = Math.max(maxShift, bow.position().distanceTo(lastSight));
        if (fleeing && workerOnly > before + .03 && p.hurtTime == 0) strides++;
        if (safe == 0 && strides > 0 && gap > RANGE + 2 && p.onGround() && !p.isInLiquid()) safe = age;
        if (!exposed && before > RANGE && gap <= RANGE && p.hasLineOfSight(bow)) {
            boolean drove = walking && workerOnly <= RANGE && before - workerOnly > .01 && p.hurtTime == 0;
            if (crossing == 0) {
                check(drove && releases == 0, "BACK_SETUP missing original job-led approach");
                crossing = age;
            } else if (replacements > 0 && !released && safe > 0) {
                reentries++;
                if (voluntary == 0 && drove && aim == 0 && draw == 0 && !bow.isAggressive() && shots == 0
                        && maxShift < .01 && lastSight.distanceTo(GOAL) > RANGE + 2 && goalGap > RANGE + 2)
                    voluntary = age;
            }
            Olympus.LOG.info("BACK_CROSS age={} shooter={} n={} walked={} keysIn={} before={} workerClosed={} bowClosed={} "
                            + "gap={} at={} mob={} goalGap={} maxShift={} aim={} draw={} hostile={} shots={} voluntary={}",
                    age, bow.getId(), replacements, drove, keysIn, before, before - workerOnly, workerOnly - gap,
                    gap, p.position(), bow.position(), goalGap, maxShift, aim, draw, bow.isAggressive(), shots, voluntary);
        }
        exposed = gap <= RANGE;
    }

    private boolean observe(int age) {
        low = Math.min(low, p.getHealth());
        boolean alive = p.isAlive() && Survival.allowed(agent, p);
        if (alive && bow.isAlive() && feet != null) movement(age);
        if (alive && retained() && ownsTrip() && unpaid() && bow.isAlive() && age < 900) return false;
        boolean dry = alive && p.onGround() && !p.isInLiquid() && !p.isOnFire();
        boolean home = dry && yard.atSiteFloor(p.blockPosition()) && HOME.distSqr(p.blockPosition()) <= 9
                && GOAL.distanceToSqr(p.position()) <= 9;
        boolean returned = retained() && !ownsTrip() && field(worker.getClass(), worker, "expedition") == null
                && trip.homebound() && (trip.detail().startsWith("returned without spruce_log from ")
                // With eleven points of food and nothing to eat the trip says so.
                || trip.detail().equals("too hungry to go for spruce_log"));
        Olympus.LOG.info("BACK_RESULT age={} job={} same={} shooter={} crossing={} releases={} replacements={} strides={} "
                        + "safe={} reentries={} voluntary={} aim={} draw={} shots={} low={} hp={} at={} distance={} dry={} "
                        + "home={} emptyReturn={} due={} clicks={} end={} detail={}",
                age, job, retained(), bow.getId(), crossing, releases, replacements, strides, safe, reentries, voluntary,
                aim, draw, shots, low, p.getHealth(), p.position(), GOAL.distanceTo(p.position()), dry, home, returned,
                yard.due(), yard.clicks(), end, trip.detail());
        try {
            check(alive && retained() && unpaid() && bow.isAlive(), "BACK_FAILURE lost worker, assignment, stock or shooter");
            check(crossing > 0 && safe > crossing && strides > 0 && replacements > 0,
                    "BACK_SETUP no real escape and replacement under the same worker");
            check(home && returned && !released && releases == replacements, "BACK_FAILURE missing dry empty return by 900");
            check(voluntary == 0, "BACK_FAILURE walked back into the stationary bow before aim or draw at " + voluntary);
            return true;
        } finally {
            if (tasks.current(agent, job)) tasks.cancel(agent, p);
            tasks.claims().releaseYard(yard);
            archive.close();
        }
    }
}
