package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** One witnessed bow per body. A site keeps its worker through a retreat but replaces its
 * BACK walk. Neither the shooter nor the worker is kept alive by this server-thread note. */
final class ArcherDetour {
    private static final Map<EntityPlayerMPFake, ArcherDetour> breaks = new WeakHashMap<>();
    private static final int RANGE = CombatPlan.ARCHER_RANGE;
    /** Ticks of a sprinting leap: seen from the air, the walk ends when the feet are down again. */
    static final int STRIDE = 12;
    private final WeakReference<Skill> owner;
    private final UUID id;
    private final Vec3 source;
    private final int start;
    private Vec3 home;
    private int confirmed = -1, first = -1;
    private WeakReference<Walk> leg;
    /** The point beside the bow that a run home over open land goes round by. */
    private Vec3 corner;

    ArcherDetour(Skill worker, UUID id, Vec3 source, int tick) {
        this.owner = new WeakReference<>(worker);
        this.id = id;
        this.source = source;
        this.start = tick;
    }

    static void breakFrom(EntityPlayerMPFake p, Skill job, Mob bow) {
        breaks.remove(p);
        if ((job instanceof Walk || job != null && job.skillName().equals("worker"))
                && !bow.isAggressive() && !bow.isUsingItem() && eligible(p))
            breaks.put(p, new ArcherDetour(job, bow.getUUID(), bow.position(), p.tickCount));
    }

    private static boolean eligible(EntityPlayerMPFake p) {
        return p.getHealth() > 6 && p.getHealth() < 12 && p.getInventory().isEmpty()
                && p.level() == p.level().getServer().overworld();
    }

    static void yielded(EntityPlayerMPFake p, Vec3 goal) {
        var note = breaks.get(p);
        if (note != null && !note.release(goal, p.tickCount)) breaks.remove(p);
    }

    boolean release(Vec3 goal, int tick) {
        if (tick < start || tick - start > STRIDE || source.distanceTo(goal) <= RANGE + 2) return false;
        home = goal;
        return true;
    }

    // Only mobs admitted by Combat's current sight rays. No polling a remembered entity.
    static void observed(EntityPlayerMPFake p, Skill job, List<Mob> bows, boolean quiet) {
        var note = breaks.get(p);
        if (note == null) return;
        Mob bow = bows.size() == 1 ? bows.getFirst() : null;
        boolean idle = bow != null && RangedCover.archer(bow) && !bow.isAggressive() && !bow.isUsingItem();
        if (!note.observe(p.tickCount, job, bows.size(), idle ? bow.getUUID() : null, idle ? bow.position() : null,
                quiet && eligible(p))) breaks.remove(p);
    }

    boolean observe(int tick, Skill job, int count, UUID shooter, Vec3 at, boolean quiet) {
        confirmed = -1;
        if (home == null || tick <= start || tick - start > 240 || owner.get() == null
                || job != null && job != owner.get() || count > 1) return false;
        // Out of sight for a moment. Whoever is on the way round still knows where it stood.
        if (count == 0) return first < 0 || corner != null;
        if (!id.equals(shooter) || at == null || source.distanceToSqr(at) > .0001) return false;
        if (job != null && quiet) confirmed = tick;
        return first < 0 || confirmed == tick;
    }

    static Vec3 bearing(EntityPlayerMPFake p, Walk walk, Vec3 goal, Vec3 direct) {
        var note = breaks.get(p);
        if (note == null || !p.onGround() || p.hurtTime > 0 || !eligible(p)) return direct;
        return note.steer(walk, p.tickCount, p.position(), goal, direct);
    }

    // Only change the bearing submitted to Navigator.openLane. It still checks the complete
    // braking sweep every step and issues no movement for an unknown or obstructed lane.
    Vec3 steer(Walk walk, int tick, Vec3 feet, Vec3 goal, Vec3 direct) {
        if (confirmed < 0 || tick < confirmed || tick - confirmed >= 4 || tick - start > 240
                || !goal.equals(home) || Math.abs(feet.y - source.y) > .1 || Math.abs(direct.y) > .1
                || first < 0 && tick != confirmed || first >= 0 && (leg.get() != walk || tick - first >= 28))
            return direct;
        double range = feet.distanceTo(source);
        double distance = direct.horizontalDistance();
        if (range <= RANGE + 1 || range > Combat.SIGHT || distance < 8 || distance > 32) return direct;
        var forward = direct.horizontal().normalize();
        var across = new Vec3(-forward.z, 0, forward.x);
        double side = source.subtract(feet).dot(across);
        // Start only if the segment clips bow range. Finish as soon as it clears by one block.
        if (clearance(feet, goal, source) >= (first < 0 ? RANGE : RANGE + 1)) return direct;
        var bend = forward.scale(5).add(across.scale(side > 0 ? -3 : 3));
        var via = feet.add(bend);
        if (clearance(feet, via, source) < RANGE + 1 || clearance(via, goal, source) < RANGE + 1) return direct;
        if (first < 0) {
            first = tick;
            leg = new WeakReference<>(walk);
        }
        return bend;
    }

    /** Where a run over open land goes next: home, or first past the bow in a wide berth. The way there is the runner's own, over ground that it has looked at. */
    static Vec3 past(EntityPlayerMPFake p, Vec3 goal) {
        var note = breaks.get(p);
        return note == null || p.hurtTime > 0 || !eligible(p) ? goal : note.past(p.tickCount, p.position(), goal);
    }

    /** The point beside the bow is reached, or no way leads there. */
    static void passed(EntityPlayerMPFake p) { breaks.remove(p); }

    Vec3 past(int tick, Vec3 feet, Vec3 goal) {
        if (tick - start > 240 || !goal.equals(home)) return goal;
        if (corner == null) {
            if (confirmed < 0 || tick < confirmed || tick - confirmed >= 4 || Math.abs(feet.y - source.y) > 4
                    || feet.distanceTo(source) <= RANGE + 1 || (corner = corner(feet, goal, source)) == null) return goal;
        } else if (clearance(feet, goal, source) >= RANGE + 1) return goal;
        return corner;
    }

    /** A point from which both ways stay out of bow range, on the side where the straight line passes. Null when that line is clear or no such point lies near. */
    static Vec3 corner(Vec3 feet, Vec3 goal, Vec3 bow) {
        if (clearance(feet, goal, bow) >= RANGE + 1) return null;
        var line = goal.subtract(feet).horizontal();
        double t = Math.clamp(bow.subtract(feet).dot(line) / Math.max(.01, line.lengthSqr()), 0, 1);
        var side = feet.add(line.scale(t)).subtract(bow).horizontal();
        if (side.length() < .5) side = new Vec3(-line.z, 0, line.x);
        for (int wide = RANGE + 2; wide <= RANGE + 10; wide += 2) {
            var at = bow.add(side.normalize().scale(wide)).with(net.minecraft.core.Direction.Axis.Y, feet.y);
            if (clearance(feet, at, bow) >= RANGE + 1 && clearance(at, goal, bow) >= RANGE + 1) return at;
        }
        return null;
    }

    static double clearance(Vec3 from, Vec3 to, Vec3 bow) {
        var line = to.subtract(from);
        double t = bow.subtract(from).dot(line) / Math.max(.01, line.lengthSqr());
        return from.add(line.scale(Math.clamp(t, 0, 1))).distanceTo(bow);
    }
}
