package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Short-lived, witnessed food reports. One observed target per round trip.
 * No entity reference crosses from the witness to the relief worker. */
final class ReliefScout {
    private record Report(UUID id, BlockPos spot, String witness, int expiry, boolean game) {}
    private final LinkedHashMap<UUID, Report> reports = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Integer> dispatched = new LinkedHashMap<>();
    private final Map<UUID, Integer> observers = new HashMap<>();
    private final Map<UUID, Integer> next = new HashMap<>();

    void observe(EntityPlayerMPFake p, Claims claims, Settlement town) {
        int tick = p.level().getServer().getTickCount();
        // One teammate at a time, every fourth tick. Only the Overworld.
        if (tick % 60 != observers.computeIfAbsent(p.getUUID(), ignored -> observers.size() * 4 % 60)
                || p.level() != p.level().getServer().overworld() || !Farm.ready(p) || !p.onGround()) return;
        var item = Provisions.witnessedMeal(p);
        if (item != null && !claims.building(item.blockPosition()) && !claims.inYard(item.blockPosition()))
            note(p, item, tick + 400, false);
        if (day(p)) {
            var animal = Hunt.witness(p, claims, town, null);
            if (animal != null) note(p, animal, tick + 600, true);
        }
        // Remember where wild herds graze for a later food trip. Bounded sight and pen checks only.
        if (tick / 60 % 4 == 0) HerdSight.observe(p, claims, town);
    }

    private void note(EntityPlayerMPFake p, net.minecraft.world.entity.Entity seen, int expiry, boolean game) {
        if (dispatched.getOrDefault(seen.getUUID(), 0) > p.level().getServer().getTickCount()) return;
        var report = new Report(seen.getUUID(), seen.blockPosition().immutable(), p.getScoreboardName(), expiry, game);
        reports.putLast(report.id, report);
        if (reports.size() > 24) reports.pollFirstEntry();
    }

    private static boolean day(EntityPlayerMPFake p) {
        return Math.floorMod(p.level().getOverworldClockTime(), 24000L) < 12000L;
    }

    /** Budget the portable bench, handle and head before committing to a
     * reported animal. Do not start a second timber trip to obtain them. */
    private static int planksForAxe(EntityPlayerMPFake p) {
        var inv = p.getInventory();
        int need = 3 + (inv.countItem(Items.STICK) >= 2 ? 0 : 2)
                + (inv.countItem(Items.CRAFTING_TABLE) > 0 ? 0 : 4);
        for (var stack : inv.getNonEquipmentItems()) if (stack.is(ItemTags.PLANKS)) need -= stack.getCount();
        if (need <= 0) return 0;
        int batches = Math.ceilDiv(need, 4);
        return CraftPlan.prepare("planks", batches, 2, MenuActions.inventory(p)).isPresent() ? batches : -1;
    }

    Skill plan(EntityPlayerMPFake p, Tasks tasks, Settlement town, EntityPlayerMPFake patient,
               BooleanSupplier requested, boolean combat, Runnable meetNearby, Supplier<Skill> field) {
        int tick = p.level().getServer().getTickCount();
        if (p.level() != p.level().getServer().overworld() || !requested.getAsBoolean()
                || !p.onGround() || !Farm.ready(p) || p.getHealth() < 16 || p.getFoodData().getFoodLevel() < 18
                || !Protection.permits(p, p.blockPosition())) return null;
        if (MealRun.portions(p) > 0) return new MealRun(patient, requested, true);
        if (p.getInventory().getFreeSlot() < 0 || tick < next.getOrDefault(p.getUUID(), 0)) return null;
        next.put(p.getUUID(), tick + 60);
        var bread = MealRequests.bake(tasks, p);
        boolean hunt = bread == null && combat && day(p) && (Hunt.axe(p) || !reports.isEmpty() && planksForAxe(p) >= 0);
        Report best = null;
        double cost = Double.POSITIVE_INFINITY;
        if (bread == null) for (var report : reports.values()) {
            if (tick > report.expiry || report.game && !hunt || tasks.claims().building(report.spot)
                    || tasks.claims().inYard(report.spot) || Protection.blocked(p.level(), report.spot)) continue;
            double there = p.blockPosition().distSqr(report.spot);
            double back = patient.blockPosition().distSqr(report.spot);
            if (there > 80 * 80 || back > 64 * 64 || Math.abs(report.spot.getY() - p.getBlockY()) > 8) continue;
            double score = there + back + (report.game ? 12000 : 0);
            if (score < cost) { best = report; cost = score; }
        }
        String source = bread != null ? "wheat" : best == null ? "fish" : best.game ? "hunt" : "drop";
        if (bread == null && best == null && (!day(p) || Husbandry.rod(p) < 0 || !Fishing.nearWater(p))) {
            bread = field.get();
            if (bread == null) return null;
            source = "garden";
        }
        if (best != null) {
            reports.remove(best.id);
            dispatched.putLast(best.id, tick + 800);
            if (dispatched.size() > 24) dispatched.pollFirstEntry();
        }
        next.put(p.getUUID(), tick + 480);
        Olympus.LOG.info("event=field_relief donor={} recipient={} source={} witness={} at={}",
                p.getScoreboardName(), patient.getScoreboardName(), source,
                best == null ? p.getScoreboardName() : best.witness,
                (best == null ? p.blockPosition() : best.spot).toShortString());
        return new Trip(tasks, town, patient, requested, best, meetNearby, bread);
    }

    private static final class Trip extends JobSteps {
        private final Tasks tasks;
        private final Settlement town;
        private final EntityPlayerMPFake patient;
        private final BooleanSupplier requested;
        private final Report report;
        private final Skill baking;
        private Runnable meetNearby;
        private boolean approached, collected, cooked, delivered;
        private int preparations, settling;

        Trip(Tasks tasks, Settlement town, EntityPlayerMPFake patient, BooleanSupplier requested, Report report,
             Runnable meetNearby, Skill baking) {
            this.tasks = tasks;
            this.town = town;
            this.patient = patient;
            this.requested = requested;
            this.report = report;
            this.meetNearby = meetNearby;
            this.baking = baking;
        }

        @Override String name() { return "finding a meal for " + patient.getScoreboardName(); }

        // AgentManager cancels an active hunt immediately if combat is switched off.
        @Override public String skillName() { return report != null && report.game ? "hunt" : "mealrun"; }

        @Override void completed(EntityPlayerMPFake p, Skill child) {
            // The last pickup can precede the end of the death animation.
            // Let it clear the crosshair and stop drifting before using a furnace.
            if (child instanceof Hunt) settling = 12;
        }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            // Do not interrupt a committed furnace transfer or a toss awaiting pickup.
            if ((preparations == 0 || approached || collected) && !cooked && !delivered && !requested.getAsBoolean()) {
                fail("request withdrawn");
                return Outcome.FAILED;
            }
            if (settling > 0) {
                settling--;
                return Outcome.RUNNING;
            }
            // Do not pull an injured resident along on the hunt. A helper returning with
            // food can ask them to leave a crowd once the two are in sight at the door.
            if (delivered && meetNearby != null && requested.getAsBoolean()
                    && p.distanceToSqr(patient) <= 4.5 * 4.5 && p.hasLineOfSight(patient)
                    && MealRun.crowded(patient, p)) {
                meetNearby.run();
                meetNearby = null;
            }
            return super.tick(p);
        }

        @Override Skill next(EntityPlayerMPFake p) {
            if (delivered) return null;
            if (!requested.getAsBoolean() || !patient.isAlive() || patient.level() != p.level() || !Farm.ready(p)
                    || p.getHealth() < 14 || p.getFoodData().getFoodLevel() < 16) return fail("request or safety changed");
            if (MealRun.portions(p) == 0 && !collected) {
                if (baking != null) {
                    // Finish the harvest and replant even if another donor
                    // reaches the patient. Recheck the request before a toss.
                    collected = cooked = true;
                    return baking;
                }
                if (report != null && report.game && !Hunt.axe(p)) {
                    int batches = planksForAxe(p);
                    if (++preparations > 3 || batches < 0 || !day(p)) return fail("no materials for a hunting axe");
                    if (batches > 0) return tasks.craft("planks", batches);
                    if (p.getInventory().countItem(Items.STICK) < 2) return tasks.craft("sticks", 1);
                    return Workshop.craft(tasks, p, p.getDirection(), "wooden_axe", 1);
                }
                if (report != null && !approached && p.blockPosition().distSqr(report.spot) > 14 * 14) {
                    approached = true;
                    return new Walk(report.spot, 5).surfaceTrip(p.blockPosition());
                }
                collected = true;
                if (report == null) return Husbandry.fish(tasks);
                if (report.game) {
                    var hunt = Hunt.reported(p, tasks.claims(), town, report.id);
                    return hunt == null ? fail("no eligible wild adult in sight") : hunt;
                }
                var item = Provisions.witnessedMeal(p);
                if (item == null || !item.getUUID().equals(report.id) || tasks.claims().building(item.blockPosition())
                        || tasks.claims().inYard(item.blockPosition())) return fail("reported meal no longer in sight");
                var gather = Provisions.rescueDrop(p, tasks.claims());
                return gather == null ? fail("no safe pickup") : gather;
            }
            if (MealRun.portions(p) == 0) return fail("no safe ration collected");
            if (baking instanceof FieldHelp garden && !approached) {
                approached = true;
                var exit = garden.leave(p, patient.blockPosition());
                if (exit != null) return exit;
            }
            if (!cooked && Provisions.count(p) == 0) {
                cooked = true;
                var food = MealRequests.cooking(tasks, p);
                if (food != null) return food;
            }
            delivered = true;
            return new MealRun(patient, requested, true);
        }
    }
}
