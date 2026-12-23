package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Who around a fighter is drawing a bow, for how long, and who has just let go. Only poses the player can see: at most
 * four archers from the last scan, each with one sight ray a tick and only while its bow is up.
 */
final class ArcherWatch {
    static final int LIMIT = 4;
    private static final double RANGE = Combat.SIGHT + 4;

    private static final class Seen {
        final Mob mob;
        /** First tick of the draw in view, or -1. */
        int since = -1;
        boolean loaded;
        /** An arrow it let go may still be in the air until this tick. */
        int flying;
        boolean looked;

        Seen(Mob mob) { this.mob = mob; }
    }

    /** The next arrow to expect: ticks until it can be let go, or 0 while it may already be in the air, and until it lands. */
    record Shot(Mob archer, int loose, int lands) {}

    private final List<Seen> seen = new ArrayList<>(LIMIT);
    /** Archers whose arrow is due within {@link ArcherRules#LEAD} ticks or may be in the air. */
    private final List<Mob> due = new ArrayList<>(LIMIT);

    /** The archers in view, nearest first, from a scan. Known ones keep their timing. */
    void scan(List<Mob> visible) {
        seen.removeIf(known -> !visible.contains(known.mob));
        for (var mob : visible) {
            if (seen.size() >= LIMIT) return;
            boolean known = false;
            for (var one : seen) known |= one.mob == mob;
            if (!known) seen.add(new Seen(mob));
        }
    }

    int count() { return seen.size(); }

    /** Is one of them within the range at which archers shoot? */
    boolean inRange(EntityPlayerMPFake p) {
        for (var one : seen) if (one.mob.distanceTo(p) <= CombatPlan.ARCHER_RANGE + 2) return true;
        return false;
    }

    List<Mob> due() { return due; }

    /** Where the archers in view stand, on the whole: nearer ones count for more. Null with none. */
    Vec3 middle(EntityPlayerMPFake p) {
        double x = 0, z = 0, sum = 0;
        for (var one : seen) {
            if (!one.mob.isAlive() || one.mob.isRemoved() || !p.hasLineOfSight(one.mob)) continue;
            double weight = 1 / Math.max(4, one.mob.distanceToSqr(p));
            x += one.mob.getX() * weight;
            z += one.mob.getZ() * weight;
            sum += weight;
        }
        return sum == 0 ? null : new Vec3(x / sum, p.getY(), z / sum);
    }

    /** Once a tick. The soonest arrow, or null when no bow is up and nothing is in the air. */
    Shot look(EntityPlayerMPFake p, int now) {
        Shot next = null;
        due.clear();
        for (int i = seen.size() - 1; i >= 0; i--) {
            var one = seen.get(i);
            var mob = one.mob;
            double distance = mob.distanceTo(p);
            if (!mob.isAlive() || mob.isRemoved() || mob.level() != p.level() || distance > RANGE) {
                seen.remove(i);
                continue;
            }
            boolean bow = mob.isUsingItem() && mob.getUseItem().is(Items.BOW);
            boolean charging = mob instanceof Pillager pillager && pillager.isChargingCrossbow();
            boolean loaded = mob instanceof Pillager && CrossbowItem.isCharged(mob.getMainHandItem());
            boolean up = (bow || charging || loaded) && p.hasLineOfSight(mob);
            // A bow already up at first sight may be most of the way drawn.
            if (up && one.since < 0) one.since = one.looked ? now : now - ArcherRules.FULL_DRAW / 2;
            one.looked = true;
            if (up && loaded && !one.loaded) one.since = now;
            one.loaded = up && loaded;
            if (!up && one.since >= 0) {
                // It let go, or it stepped out of view. Either way treat a full draw as an arrow in the air.
                if (now - one.since >= ArcherRules.FULL_DRAW - 3) one.flying = now + ArcherRules.arrowTicks(distance);
                one.since = -1;
            }
            int loose = up ? ArcherRules.untilLoose(now - one.since, mob instanceof Pillager, loaded)
                    : now < one.flying ? 0 : -1;
            if (loose >= 0 && loose <= ArcherRules.LEAD) due.add(mob);
            if (loose >= 0 && (next == null || loose < next.loose())) next = new Shot(mob, loose,
                    up ? loose + ArcherRules.arrowTicks(distance) : one.flying - now);
        }
        return next;
    }
}
