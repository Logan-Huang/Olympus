package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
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
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable opening only. A yard walk passes a free bow skeleton off to the east. */
public final class DistantArcherProbe implements SiteLab {
    private static final BlockPos START = new BlockPos(216, SiteStage.FLOOR, 216);
    private static final BlockPos YARD = START.north(36);
    private static final int NOTICE = field(Combat.class, null, "NOTICE");
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final UUID job = UUID.randomUUID();
    private EntityPlayerMPFake p;
    private Skeleton bow;
    private Walk walk;
    private Tasks tasks;
    private Object state;
    private Combat fighter;
    private int ticks, staged, contact, first, since, scans, choice, walkAtChoice;
    private int engaged, paused, bare, keys, strides, aimed, aggressive, drawing, shot, incoming, hurt, near;
    private Vec3 start, spawn, atChoice, before, previousFeet, previousBow;
    private boolean toward;
    private double advance, maxEast;
    private String outcome = "active", miss;

    @Override public int limit() { return 1200; }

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
            SiteStage.put(p, START);
            staged = ticks;
        } else if (walk == null) {
            check(ticks - staged < 500, "DISTANT_SETUP terrain never ready");
            if (ticks - staged < 24 || !p.onGround() || !level.isPositionEntityTicking(YARD)
                    || !level.isPositionEntityTicking(START.east(23).north(7))) return false;
            SiteStage.kit(p, Map.of());
            p.setHealth(19);
            p.getFoodData().setFoodLevel(17);
            walk = new Walk(YARD, 8).timberReturn(p.blockPosition(), tasks.claims());
            tasks.start(agent, p, job, walk, result -> {
                check(job.equals(result.id()) && agent.equals(result.agent()), "DISTANT_FAILURE wrong walk receipt");
                outcome = result.status();
            });
        } else if (contact == 0) {
            check(ticks - staged < 600 && same() && tasks.assigned(agent, walk), "DISTANT_SETUP no active yard walk");
            if (p.onGround() && START.getZ() + .5 - p.getZ() >= 2) encounter();
        } else return observe(ticks - contact);
        return false;
    }

    private void encounter() {
        check(Survival.allowed(agent, p) && p.getHealth() == 19 && p.getArmorValue() == 0
                && p.getInventory().isEmpty() && !Armory.armed(p) && walkTicks() > 0, "DISTANT_SETUP wrong walker");
        AgentManager manager = field(Olympus.class, null, "manager");
        Reflexes reflexes = field(AgentManager.class, manager, "reflexes");
        Map<Agent, ?> states = field(Reflexes.class, reflexes, "states");
        state = states.get(agent);
        check(state != null, "DISTANT_SETUP no reflexes");
        fighter = field(state.getClass(), state, "fighter");
        previousFeet = start = p.position();
        previousBow = spawn = start.add(23, 0, -4.7);
        bow = EntityTypes.SKELETON.create(p.level(), EntitySpawnReason.EVENT);
        check(bow != null, "DISTANT_SETUP no skeleton");
        bow.getRandom().setSeed(21);
        bow.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        bow.snapTo(spawn, 90, 0);
        check(!bow.isNoAi() && p.level().isPositionEntityTicking(bow.blockPosition()) && p.level().noCollision(bow)
                && p.level().addFreshEntity(bow) && p.hasLineOfSight(bow) && bow.hasLineOfSight(p)
                && bow.getTarget() == null, "DISTANT_SETUP no unobstructed idle opening");
        contact = ticks;
        Olympus.LOG.info("DISTANT_START job={} id={} at={} goal={} walk={} mob={} gap={} hp={} food={} notice={}",
                job, bow.getId(), start, YARD, walkTicks(), spawn, p.distanceTo(bow), p.getHealth(),
                p.getFoodData().getFoodLevel(), NOTICE);
        // From here on observe only. Reflexes have chosen the action before level physics.
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (level == p.level() && p.isAlive() && bow.isAlive()) decision(ticks - contact + 1);
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (shot == 0 && entity instanceof AbstractArrow arrow && arrow.getOwner() == bow) shot = ticks - contact + 1;
        });
    }

    private int walkTicks() { return field(Walk.class, walk, "ticks"); }
    private boolean same() { return tasks.current(agent, job) && tasks.job(agent) == walk; }
    private int counter(String name) { return field(Combat.class, fighter, name); }
    private boolean flag(String name) { return field(Combat.class, fighter, name); }

    private boolean danger(int age) {
        if (aimed == 0 && bow.getTarget() == p) aimed = age;
        if (aggressive == 0 && bow.isAggressive()) aggressive = age;
        if (drawing == 0 && bow.isUsingItem()) drawing = age;
        if (hurt == 0 && (p.hurtTime > 0 || p.getHealth() < 19)) hurt = age;
        if (near == 0 && p.distanceTo(bow) <= CombatPlan.ARCHER_RANGE) {
            near = age;
            // Which motion alone would have crossed the boundary since the last sample?
            Olympus.LOG.info("DISTANT_RANGE age={} previous={} workerOnly={} bowOnly={} actual={}", age,
                    previousFeet.distanceTo(previousBow), p.position().distanceTo(previousBow),
                    previousFeet.distanceTo(bow.position()), p.distanceTo(bow));
        }
        previousFeet = p.position();
        previousBow = bow.position();
        return aimed + aggressive + drawing + shot + incoming + hurt + near > 0;
    }

    private void decision(int age) {
        before = p.position();
        int now = field(state.getClass(), state, "now");
        boolean current = counter("clock") == now;
        boolean tracking = current && field(Combat.class, fighter, "target") == bow;
        boolean held = same() && !tasks.assigned(agent, walk);
        String plan = field(Combat.class, fighter, "plan").toString();
        if (incoming == 0 && current && field(Combat.class, fighter, "incoming") != null) incoming = age;
        boolean threatened = danger(age);
        if (choice == 0 && !threatened) {
            if (!same() || !p.hasLineOfSight(bow) || p.distanceTo(bow) > Combat.SIGHT
                    || bow.getTarget() != null || field(Combat.class, fighter, "assist") != null) {
                miss = "interrupted sight, job or outside help before notice";
                return;
            }
            Map<Integer, ?> sightings = field(Combat.class, fighter, "sightings");
            Object sight = sightings.get(bow.getId());
            if (current && sight != null && (int) field(sight.getClass(), sight, "last") == now) {
                int[] ids = field(Combat.class, fighter, "seenIds");
                if (!flag("busy") || counter("seenCount") != 1 || ids[0] != bow.getId())
                    miss = "expected one visible candidate for a busy worker";
                if (first == 0) {
                    first = age;
                    since = field(sight.getClass(), sight, "since");
                    if (since != now) miss = "stale sighting";
                }
                scans++;
                if (now - since >= NOTICE) {
                    choice = age;
                    atChoice = before;
                    walkAtChoice = walkTicks();
                }
                if (tracking && (flag("urgent") || flag("provoked") || flag("onCall")
                        || !"hostile".equals(field(Combat.class, fighter, "reason")))) miss = "other combat request";
                Olympus.LOG.info("DISTANT_SCAN age={} id={} since={} now={} gap={} hp={} walk={} choice={} idleBow=true "
                                + "tracking={} plan={} held={} reason={} urgent={} provoked={} onCall={} at={} mob={}",
                        age, bow.getId(), since, now, p.distanceTo(bow), p.getHealth(), walkTicks(), choice, tracking,
                        plan, held, field(Combat.class, fighter, "reason"), flag("urgent"), flag("provoked"),
                        flag("onCall"), before, bow.position());
            }
            if (choice == 0 && (held || tracking)) miss = "interrupted before notice";
        }
        toward = false;
        if (choice == 0 || threatened) return;
        if (held) paused++;
        if (tracking && engaged == 0) engaged = age;
        if (tracking && held && plan.equals("BARE")) {
            bare++;
            var pack = Survival.inputs(p);
            float forward = field(EntityPlayerActionPack.class, pack, "forward");
            float strafe = field(EntityPlayerActionPack.class, pack, "strafing");
            var input = new Vec3(strafe, 0, forward).yRot((float) -Math.toRadians(p.getYRot()));
            toward = input.x > .2 && p.onGround();
            if (toward) keys++;
        }
    }

    private boolean observe(int age) {
        boolean threatened = danger(age);
        if (toward && p.hurtTime == 0 && p.getX() - before.x > .03) {
            advance += p.getX() - before.x;
            strides++;
        }
        if (choice > 0) maxEast = Math.max(maxEast, p.getX() - atChoice.x);
        boolean alive = p.isAlive() && bow.isAlive();
        if (miss == null && alive && same() && !threatened && age < (choice == 0 ? NOTICE + 16 : choice + 60)) return false;
        double north = choice == 0 ? 0 : atChoice.z - p.getZ();
        int work = choice == 0 ? 0 : walkTicks() - walkAtChoice;
        Olympus.LOG.info("DISTANT_RESULT age={} job={} same={} outcome={} id={} first={} scans={} choice={} engaged={} "
                        + "paused={} bare={} keys={} strides={} advance={} maxEast={} workerEast={} mobWest={} gap={} "
                        + "near={} aimed={} aggressive={} drawing={} shot={} incoming={} hurt={} hp={} work={} north={} at={} mob={}",
                age, job, same(), outcome, bow.getId(), first, scans, choice, engaged, paused, bare, keys, strides,
                advance, maxEast, p.getX() - start.x, spawn.x - bow.getX(), p.distanceTo(bow), near, aimed, aggressive,
                drawing, shot, incoming, hurt, p.getHealth(), work, north, p.position(), bow.position());
        check(miss == null, "DISTANT_SETUP " + miss);
        check(choice > first && scans >= 2, "DISTANT_SETUP no undisturbed opening through notice, danger=" + threatened);
        check(engaged == 0 && paused == 0, "DISTANT_FAILURE interrupted for a distant idle bow before danger");
        check(alive && !threatened, "DISTANT_SETUP danger or lost shooter before clean follow-up");
        boolean finished = outcome.equals("succeeded") && !tasks.busy(agent);
        check((finished || same() && tasks.assigned(agent, walk)) && work > 0 && north >= 8 && maxEast < 2,
                "DISTANT_FAILURE did not continue the original straight yard walk");
        return true;
    }
}
