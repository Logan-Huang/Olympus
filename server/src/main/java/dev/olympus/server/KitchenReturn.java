package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.function.BooleanSupplier;

/** An optional last walk on the same FOOD shift. Only MealRun can deliver a ration. */
final class KitchenReturn implements Skill {
    private final Skill work;
    private final EntityPlayerMPFake cook, patient;
    private final Claims claims;
    private final SchematicBuild site;
    private final BlockPos yard;
    private final BooleanSupplier requested, urgent;
    private final Bread before;
    private Skill child;
    private int departed;
    private boolean aisle, single;
    private String result;

    record Bread(int plain, int crafted) {
        static Bread read(EntityPlayerMPFake p) {
            return new Bread(Progression.count(p, Items.BREAD), p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD));
        }

        boolean paidSince(Bread start) {
            return plain >= 2 && plain > start.plain && crafted - start.crafted >= plain - start.plain;
        }

        boolean paidSingleSince(Bread start) {
            return start.plain == 0 && plain == 1 && crafted - start.crafted == 1;
        }
    }

    // Leave one food point for the journey above the single-portion donation floor.
    // Check explicitly: lastResort also accepts a pair of rotten flesh at lower health.
    static boolean canCarryLast(boolean urgent, int portions, float health, int food, boolean departing) {
        return urgent && portions == 1 && health >= 16 && food >= (departing ? 19 : 18);
    }

    // The dispatch gate uses body positions, including height. Never widen it to MealRun's pursuit limit.
    static boolean nearby(Vec3 from, Vec3 to, boolean single) {
        int range = single ? 32 : 64;
        return from.distanceToSqr(to) <= range * range && Math.abs(from.y - to.y) <= 10;
    }

    static Outcome approach(int elapsed, boolean valid, boolean grounded, Vec3 from, Vec3 to, boolean single) {
        if (!valid || elapsed < 0 || elapsed >= 900) return Outcome.FAILED;
        return grounded && nearby(from, to, single) ? Outcome.SUCCESS : Outcome.RUNNING;
    }

    static boolean inBounds(BlockPos from, BlockPos yard, BlockPos recipient) {
        return from.distSqr(yard) <= 112 * 112 && Math.abs(from.getY() - yard.getY()) <= 40
                && recipient.distSqr(yard) <= 16 * 16 && Math.abs(recipient.getY() - yard.getY()) <= 8;
    }

    // Increasing priority. Only a member can ask for the cook's last loaf.
    enum Recipient { NONE, RESIDENT, MEMBER }

    static Recipient recipient(Claims claims, SchematicBuild site, Agent patient, BlockPos feet,
                               boolean critical, boolean unassigned) {
        if (!site.active() || !claims.sites().contains(site)) return Recipient.NONE;
        if (site.working(patient) || site.volunteers(patient)) return Recipient.MEMBER;
        // The resident must remain inside this yard, including its paths, with no overlapping claim.
        return critical && unassigned && claims.inYard(feet) && !claims.inYard(feet, site)
                ? Recipient.RESIDENT : Recipient.NONE;
    }

    static boolean open(MealRequests meals, Agent helper, Agent patient, int now) {
        // Check an existing request without opening a new one or reserving it against other donors.
        return !helper.equals(patient) && meals.overdue(patient, now)
                && meals.canBring(helper, patient, now) && meals.ready(patient, now, true);
    }

    static Skill attach(Skill work, Vec3 kitchen, EntityPlayerMPFake cook, EntityPlayerMPFake patient,
                        Claims claims, SchematicBuild site, BooleanSupplier requested, BooleanSupplier urgent) {
        if (!(work instanceof FieldHelp || work instanceof Workshop.BenchJob) || cook == patient
                || !inBounds(BlockPos.containing(kitchen), site.rally(), patient.blockPosition())
                || !site.active() || !claims.sites().contains(site) || !requested.getAsBoolean()
                || nearby(kitchen, patient.position(), urgent.getAsBoolean())) return work;
        return new KitchenReturn(work, cook, patient, claims, site, requested, urgent);
    }

    private KitchenReturn(Skill work, EntityPlayerMPFake cook, EntityPlayerMPFake patient,
                          Claims claims, SchematicBuild site, BooleanSupplier requested, BooleanSupplier urgent) {
        this.child = this.work = work;
        this.cook = cook;
        this.patient = patient;
        this.claims = claims;
        this.site = site;
        this.yard = site.rally().immutable();
        this.requested = requested;
        this.urgent = urgent;
        this.before = Bread.read(cook);
    }

    private boolean paid(Bread bread) {
        if (!single) return bread.paidSince(before) && MealRun.spare(cook);
        return bread.paidSingleSince(before) && canCarryLast(urgent.getAsBoolean(), MealRun.portions(cook),
                cook.getHealth(), cook.getFoodData().getFoodLevel(), child == work) && MealRun.lastResort(cook, patient);
    }

    private boolean eligible(Bread bread) {
        return site.active() && claims.sites().contains(site) && yard.equals(site.rally())
                && cook.level() == cook.level().getServer().overworld() && cook.level() == patient.level()
                && patient.isAlive() && !patient.isRemoved() && !patient.isInvisibleTo(cook)
                && inBounds(cook.blockPosition(), yard, patient.blockPosition()) && requested.getAsBoolean()
                && Farm.ready(cook) && paid(bread)
                && Protection.permits(cook, cook.blockPosition()) && Protection.permits(cook, yard)
                && Protection.permits(cook, patient.blockPosition()) && Protection.permits(patient, patient.blockPosition())
                && MenuActions.hasRoom(patient, Items.BREAD.getDefaultInstance());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (p != cook || result != null) return Outcome.FAILED;
        int now = p.level().getServer().getTickCount();
        if (child == work) {
            var baked = work.tick(p);
            if (baked != Outcome.SUCCESS) return baked;
            // Never downgrade an ordinary trip to an emergency after losing the reserve.
            var bread = Bread.read(p);
            single = bread.plain() == 1;
            if (!p.onGround() || !eligible(bread) || nearby(p.position(), patient.position(), single)) return baked;
            // Close the bench and release the aisle before walking. Never repeat an interaction on retreat.
            work.stop(p);
            child = null;
            departed = now;
            if (work instanceof FieldHelp field) {
                child = field.leave(p, yard);
                aisle = child != null;
            }
            return Outcome.RUNNING;
        }
        var decision = approach(now - departed, eligible(Bread.read(p)), p.onGround(), p.position(), patient.position(), single);
        if (decision != Outcome.RUNNING) return finish(p, decision == Outcome.SUCCESS);
        if (child == null) child = new Walk(yard, 8).surfaceHome(p.blockPosition());
        var walking = child.tick(p);
        if (walking == Outcome.RUNNING) return walking;
        if (walking == Outcome.FAILED) return finish(p, false);
        if (!aisle) return finish(p, p.onGround() && nearby(p.position(), patient.position(), single));
        child.stop(p);
        child = null;
        aisle = false;
        return Outcome.RUNNING;
    }

    private Outcome finish(EntityPlayerMPFake p, boolean close) {
        result = close ? "back in range with bread" : "stopped returning with bread";
        stop(p);
        return close ? Outcome.SUCCESS : Outcome.FAILED;
    }

    @Override public String skillName() { return work.skillName(); }
    @Override public String detail() {
        return result != null ? result : child == work ? work.detail() : "returning to the yard with bread";
    }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        return child == null || child.yieldForRetreat(p);
    }
    @Override public boolean canResumeAway() { return child != work || work.canResumeAway(); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (child != null) child.stop(p);
        child = null;
        if (result == null) result = "stopped kitchen shift";
    }
}
