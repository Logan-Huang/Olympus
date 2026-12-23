package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The builders have wood and no iron, the miners have iron and stand behind a shield already. One ingot stops
 * the arrows for a whole life, so before a miner forges armor it brings each builder above ground an ingot.
 * They are thrown to them like any other hand-over, and only what the pack really holds is given away.
 */
final class ShieldRun implements Skill {
    /** Most builders are shot between dusk and midnight. The one who comes has a shield, so an evening trip still pays. */
    private static final int LEAVE = 14_000, LAST = 17_000;
    private static final int RANGE = 128;

    private final Tasks tasks;
    private final Set<UUID> tried = new HashSet<>();
    private EntityPlayerMPFake mate;
    private Walk approach, around;
    private BlockPos seen;
    private HandOver toss;
    private int ticks, given, legs, stumbles, walks, misses, nextToss, still, patience;
    private String detail = "bringing iron for shields";

    private ShieldRun(Tasks tasks) { this.tasks = tasks; }

    static Civilization.Decision plan(Agent agent, EntityPlayerMPFake p, Tasks tasks, Direction side,
                                      MineTrail trail, boolean combat, int failures) {
        if (!combat || failures >= 2 || !Civilization.miner(agent) || trail.returning() || !p.onGround() || !Farm.ready(p)
                || p.level().dimension() != Level.OVERWORLD || !p.getOffhandItem().is(Items.SHIELD)
                || !FieldKit.advancedPick(p) || p.getHealth() < 14) return null;
        int now = p.level().getServer().getTickCount();
        if (tasks.courier != null && !tasks.courier.equals(agent) && now < tasks.courierUntil) return null;
        long clock = Math.floorMod(p.level().getOverworldClockTime(), 24000L);
        if (clock >= (trail.active() ? LEAVE : LAST)) return null;
        int ingots = p.getInventory().countItem(Items.IRON_INGOT), raw = p.getInventory().countItem(Items.RAW_IRON);
        if (ingots + raw == 0) return null;
        int load = ArmorPlan.shields((int) tasks.crew.get().stream().filter(mate -> unguarded(p, mate)).count(), ingots + raw);
        if (load == 0) return null;
        Civilization.Decision next;
        if (ingots < load) next = FieldKit.smeltIron("Smelt iron for the crew's shields", p, tasks, side, trail, load - ingots);
        else if (trail.active()) next = trail.retrace(tasks, p, false, true);
        else next = new Civilization.Decision(new Civilization.Goal("Bring iron for shields",
                    List.of("Climb out of the mine", "Throw each builder an ingot"), 1, load + " ingots", ""), new ShieldRun(tasks));
        if (next != null) {
            tasks.courier = agent;
            tasks.courierUntil = now + 2400;
        }
        return next;
    }

    /** A builder who works above ground within reach, without a shield and without the iron for one. */
    private static boolean unguarded(EntityPlayerMPFake p, EntityPlayerMPFake mate) {
        return mate != p && mate.isAlive() && mate.level() == p.level() && mate.getOffhandItem().isEmpty()
                && mate.getInventory().countItem(Items.SHIELD) == 0 && mate.getInventory().countItem(Items.IRON_INGOT) == 0
                && mate.getInventory().getFreeSlot() >= 0
                && mate.position().subtract(p.position()).horizontalDistanceSqr() <= RANGE * RANGE;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 2400 || !p.isAlive() || p.containerMenu != p.inventoryMenu) return end("ran out of time");
        if (toss != null) {
            var result = toss.tick(p);
            if (result == Outcome.RUNNING) return result;
            toss.stop(p);
            tasks.endMeeting(mate, p);
            if (result == Outcome.SUCCESS) {
                given++;
                Olympus.LOG.info("event=shield_iron donor={} recipient={} left={}", p.getScoreboardName(),
                        mate.getScoreboardName(), p.getInventory().countItem(Items.IRON_INGOT));
                mate = null;
            } else {
                // The partner went on working or stepped onto the toss. Wait for the next quiet moment.
                Olympus.LOG.info("event=shield_iron_missed donor={} recipient={} reason={}", p.getScoreboardName(),
                        mate.getScoreboardName(), toss.detail());
                nextToss = ticks + 40;
                if (++misses >= 3 || toss.thrown()) mate = null;
            }
            toss = null;
            return Outcome.RUNNING;
        }
        if (mate == null) {
            if (!p.onGround()) return Outcome.RUNNING;
            if (p.getInventory().countItem(Items.IRON_INGOT) == 0) return end("no iron left");
            mate = tasks.crew.get().stream().filter(other -> !tried.contains(other.getUUID()) && unguarded(p, other))
                    .min(Comparator.comparingDouble(p::distanceToSqr)).orElse(null);
            if (mate == null) return end("everyone has been served");
            tried.add(mate.getUUID());
            legs = stumbles = walks = misses = still = patience = 0;
            detail = "bringing " + mate.getScoreboardName() + " iron for a shield";
        }
        if (!unguarded(p, mate)) return skip(p);
        // The walk ended below someone up in a tree or on a wall. They come down again.
        if (legs > 0 && approach == null && Math.abs(mate.getY() - p.getY()) > 1.6 && p.position().subtract(mate.position()).horizontalDistance() < 6) {
            return await(p);
        }
        // The ordinary walk finds the way. The last steps follow a partner who may still be moving.
        if (p.distanceToSqr(mate) > 5 * 5 || !p.hasLineOfSight(mate)) {
            if (approach == null || seen.distSqr(mate.blockPosition()) > 12 * 12) {
                if (approach != null) approach.stop(p);
                // A woodcutter moves on from tree to tree. Follow for a while.
                if (++legs > 14) return skip(p);
                seen = mate.blockPosition().immutable();
                approach = new Walk(seen, 3).surfaceTrip(p.blockPosition());
            }
            var result = approach.tick(p);
            if (result == Outcome.RUNNING) return result;
            approach.stop(p);
            approach = null;
            return result == Outcome.FAILED && ++stumbles >= 3 ? skip(p) : Outcome.RUNNING;
        }
        if (approach != null) approach.stop(p);
        approach = null;
        if (ticks < nextToss) return Outcome.RUNNING;
        // Anyone on the move is asked to stop for a moment. A cut or a craft is finished first.
        still = mate.getDeltaMovement().horizontalDistance() < 0.03 ? still + 1 : 0;
        if (!tasks.meet(mate, p) && still < 30) return await(p);
        var away = p.position().subtract(mate.position()).horizontal();
        if (away.length() < 1.1) {
            // Too close to throw: the donor would pick it up again.
            var room = stepBack(p, away.length() < 0.05 ? p.getLookAngle().horizontal().reverse().normalize() : away.normalize());
            if (room != null) Navigator.steer(p, room, p.getDeltaMovement().horizontalDistance() < 0.1);
            if (room != null || away.length() < 0.86) return ++walks > 80 ? skip(p) : Outcome.RUNNING;
        }
        boolean near = p.distanceToSqr(mate) <= 2.2 * 2.2;
        if (!near || !Sight.clearToss(p, HandOver.aim(p, mate))) {
            // Once near, a furnace, a chest or a fence between the two would stop the ingot. Go around it.
            if (around == null) around = new Walk(mate.blockPosition(), near ? 1.3 : 1.9);
            var result = around.tick(p);
            if (result == Outcome.RUNNING) return result;
            String why = around.detail();
            clearWay(p);
            if (result == Outcome.FAILED || near && !Sight.clearToss(p, HandOver.aim(p, mate))) {
                nextToss = ticks + 40;
                Olympus.LOG.info("event=shield_iron_blocked donor={} recipient={} at={} to={} walk={}", p.getScoreboardName(),
                        mate.getScoreboardName(), p.position(), mate.position(), why);
                return ++misses >= 3 ? skip(p) : Outcome.RUNNING;
            }
            return ++walks > 60 ? skip(p) : Outcome.RUNNING;
        }
        clearWay(p);
        Survival.inputs(p).stopMovement();
        toss = new HandOver(mate, "iron_ingot", 1);
        return Outcome.RUNNING;
    }

    /** Straight back, or past the bench behind. Null in a corner. */
    private static Vec3 stepBack(EntityPlayerMPFake p, Vec3 away) {
        if (!p.onGround()) return null;
        for (int turn : new int[]{0, 45, -45, 90, -90}) {
            var way = away.yRot((float) Math.toRadians(turn));
            if (MeleeDefense.footing(p, way)) return way;
        }
        return null;
    }

    private Outcome await(EntityPlayerMPFake p) {
        Survival.inputs(p).stopMovement();
        return ++patience > 400 ? skip(p) : Outcome.RUNNING;
    }

    private void clearWay(EntityPlayerMPFake p) {
        if (around != null) around.stop(p);
        around = null;
    }

    private Outcome skip(EntityPlayerMPFake p) {
        Olympus.LOG.info("event=shield_iron_skipped donor={} recipient={} at={} to={} legs={} waited={} misses={}", p.getScoreboardName(),
                mate.getScoreboardName(), p.position(), mate.position(), legs, patience, misses);
        tasks.endMeeting(mate, p);
        clearWay(p);
        if (approach != null) approach.stop(p);
        approach = null;
        mate = null;
        return Outcome.RUNNING;
    }

    private Outcome end(String why) {
        detail = "gave out " + given + " ingots, " + why;
        return given > 0 ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean canResumeAway() { return true; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        stop(p);
        return true;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (approach != null) approach.stop(p);
        if (toss != null) toss.stop(p);
        clearWay(p);
        if (mate != null) tasks.endMeeting(mate, p);
        approach = null;
        toss = null;
    }
}
