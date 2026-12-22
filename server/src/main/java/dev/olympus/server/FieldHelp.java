package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.Vec3;

/** A recorded crew field can still produce bread while its planter is away. */
final class FieldHelp extends JobSteps {
    private final Tasks tasks;
    private final RiversideGarden.Site field;
    private boolean approached, walked;
    private BlockPos approach;
    private boolean triedNear, triedFar;
    private final boolean bake;
    private final boolean recovery;
    private final KitchenGarden planter;
    private boolean baking, leftAisle;
    private boolean missedDrop;
    private int batches, dressed, harvested, repaired;

    FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake) {
        this(tasks, field, bake, null);
    }

    /** Finish the planter's trip with the crop check before the next village assignment. */
    FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake, KitchenGarden planter) {
        this(tasks, field, bake, planter, false);
    }

    static FieldHelp recovery(Tasks tasks, RiversideGarden.Site field) {
        return new FieldHelp(tasks, field, true, null, true);
    }

    private FieldHelp(Tasks tasks, RiversideGarden.Site field, boolean bake, KitchenGarden planter, boolean recovery) {
        this.tasks = tasks;
        this.recovery = recovery;
        this.field = field;
        this.bake = bake;
        this.planter = planter;
    }

    @Override String name() { return baking ? "baking a loaf for the village" : "helping grow wheat for the village"; }
    @Override public String skillName() { return "garden"; }

    boolean baking() { return baking; }

    /** Leave the rows on a short, witnessed leg before routing across town.
     * Neither planted farmland nor the water at the river end is a tread. */
    Walk leave(EntityPlayerMPFake p, BlockPos destination) {
        if (harvested == 0 || !field.established(p, tasks.claims())) return null;
        int span = field.rainFed() ? 2 : 3;
        BlockPos best = null;
        var terrain = new NavigationTerrain(p);
        for (int sign : new int[]{-1, 1}) {
            if (sign == 1 && !field.rainFed()) continue;
            var end = field.center().relative(field.river(), sign * span);
            var floor = terrain.at(new NavigationRoute.Cell(end.getX(), end.getZ()));
            // Like the harvest stance, the dry end of a hillside aisle
            // can be one normal step down from the path.
            if (field.rainFed() && floor.level(end.getY() - 1)) end = end.below();
            if (tasks.claims().inYard(end) || tasks.claims().building(end)
                    || !Protection.canWalk(p, end)
                    || !floor.level(end.getY())) continue;
            if (best == null || end.distSqr(destination) < best.distSqr(destination)) best = end;
        }
        return best == null ? null : recovery ? Walk.toSafety(p, best, .24) : new Walk(best, .24);
    }

    // The shortest line to the aisle can end beside wheat on an unwalkable
    // row. Change the bearing to one end, then aim down the aisle. The
    // river end of an irrigated field is water, never a second approach.
    @Override boolean reposition(EntityPlayerMPFake p, Walk failed) {
        if (!failed.obstructed() || !p.onGround() || !Farm.ready(p, recovery) || baking
                || field.center().distSqr(p.blockPosition()) > 10 * 10) return false;
        int span = field.rainFed() ? 2 : 3;
        var near = field.center().relative(field.river(), -span);
        var far = field.center().relative(field.river(), span);
        if (!triedNear && (triedFar || !field.rainFed() || near.distSqr(p.blockPosition()) <= far.distSqr(p.blockPosition()))) {
            approach = near;
            triedNear = true;
        } else if (field.rainFed() && !triedFar) {
            approach = far;
            triedFar = true;
        } else return false;
        walked = false;
        return true;
    }

    // A drop may roll out of sight down the bank. The old crop must
    // already be replanted. Stay on the aisle and allow one replacement
    // from the remaining ripe surplus, counting only real inventory.
    @Override boolean recover(EntityPlayerMPFake p, Skill failed) {
        if (!(failed instanceof Farm crop) || !crop.replantedWheat() || missedDrop
                || !bake || !Farm.ready(p, recovery) || !p.onGround() || !field.established(p, tasks.claims())) return false;
        missedDrop = true;
        walked = false;
        return true;
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (baking) return null;
        var center = field.center();
        if (!Farm.ready(p, recovery) || !p.onGround() || p.level() != p.level().getServer().overworld()
                || !field.accessible(p, tasks.claims())) return fail("garden unavailable");
        int needed = 3 - p.getInventory().countItem(Items.WHEAT);
        if (bake && needed <= 0) {
            // Wheat on both sides of a narrow aisle can leave no safe
            // place for a bench. Try a visible dry end before unpacking.
            if (!leftAisle && harvested > 0 && field.rainFed()) {
                leftAisle = true;
                var exit = leave(p, p.blockPosition());
                if (exit != null) return exit;
                // Wheat obscures the end bank from the middle of a sunken
                // path. Take one step along its witnessed aisle for a view.
                if (recovery) return Walk.toSafety(p, center.relative(field.river()), .2);
            }
            baking = true;
            var loaf = recovery ? Workshop.rescueBread(tasks, p) : MealRequests.bake(tasks, p);
            return loaf != null ? loaf : fail("need a workbench to bake bread");
        }
        // Claim the aisle on the first actual step. Another helper can take
        // a different job while we approach. Cancellation releases this claim.
        if (!tasks.claims().acquire(p, center, this)) return fail("garden already attended");
        boolean owner = planter != null;
        double distance = p.position().distanceToSqr(Vec3.atBottomCenterOf(center));
        if (approach != null) {
            var end = approach;
            approach = null;
            return recovery ? Walk.toSafety(p, end, 1.05) : new Walk(end, 1.05).surfaceTrip(p.blockPosition());
        }
        // A precise aisle stop is a local walk. Travel across the hillside
        // first, then center up to see both rows and the two ends of the path.
        if (distance > 2.25 && !approached) {
            approached = true;
            double radius = distance > 25 ? 3.5 : 1.25;
            return recovery ? Walk.toSafety(p, center, radius) : new Walk(center, radius).surveyTrip(p.blockPosition());
        }
        if (distance > .64) {
            if (walked) return fail("too far from the aisle");
            walked = true;
            return recovery ? Walk.toSafety(p, center, .24) : new Walk(center, .24);
        }
        if (!field.established(p,tasks.claims())) return fail("cannot confirm the garden path");
        if (!recovery && repaired < GardenLayout.HOE) {
            var repair = field.repair(p, tasks.claims());
            if (repair != null) return repair;
        }
        int ripe = 0;
        BlockPos young = null, mature = null;
        for (var plot : field.plots()) {
            if (!Protection.permits(p,plot) || tasks.claims().inYard(plot) || tasks.claims().building(plot)
                    || Farm.cropAim(p, plot) == null) continue;
            var seen = p.level().getBlockState(plot);
            if (!seen.is(Blocks.WHEAT)) continue;
            if (((CropBlock)Blocks.WHEAT).isMaxAge(seen)) {
                ripe++;
                mature = plot;
            }
            else if (young == null) young = plot;
        }
        // Helpers take a whole loaf's worth. The planter keeps partial
        // harvests for the next visit. Never crowd an occupied row.
        // Once the volunteer saw enough for bread and started, a nearby
        // wheat stalk can hide another after a pickup. Take one visible
        // ripe plant at a time and check the view again from the aisle.
        if (bake && ripe >= (owner || harvested > 0 ? 1 : needed) && harvested < 3
                && p.level().getEntities(p, new net.minecraft.world.phys.AABB(center).inflate(3),
                other -> other instanceof net.minecraft.server.level.ServerPlayer && !other.isSpectator()
                        && !other.isInvisibleTo(p) && p.hasLineOfSight(other)).isEmpty()) {
            return Farm.ownWheat(tasks.claims(), mature, field, recovery);
        }
        if (recovery) return fail("no ripe loaf available");
        if (ripe >= 3 || young == null || dressed >= (bake ? 9 : 6)) return null;
        if (Farm.slot(p,Items.BONE_MEAL) >= 0) return new TendWheat(tasks.claims(), young);
        if (batches >= 5 || Farm.slot(p,Items.BONE) < 0 || p.getInventory().getFreeSlot() < 0) return null;
        batches++;
        return tasks.craft("bone_meal",1);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof Cultivate) {
            repaired++;
            Olympus.LOG.info("event=field_reseed agent={} center={} restored={}", p.getScoreboardName(),
                    field.center().toShortString(), repaired);
        }
        if (child instanceof Farm) {
            harvested++;
            walked = false;
        } else if (baking) {
            if (planter != null) planter.loaf();
            Olympus.LOG.info("event=field_bread agent={} harvested={} carried={}",p.getScoreboardName(),
                    harvested,p.getInventory().countItem(Items.BREAD));
        }
        if (child instanceof TendWheat) {
            dressed++;
            Olympus.LOG.info("event=field_help agent={} center={} rounds={}",p.getScoreboardName(),
                    field.center().toShortString(),dressed);
        }
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
        if (planter != null) planter.returned(p.level().getServer().getTickCount(), done(), harvested + dressed + repaired > 0);
    }
}
