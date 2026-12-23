package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Dig from a dry bank beside the marked column. Only cut a witnessed beach face. */
final class TreasureDig extends JobSteps {
    private final Tasks tasks;
    private final BlockPos top, stand;
    private final boolean wet;
    private BlockPos landing;
    private int depth;
    private boolean refilling, looted, step;
    private enum Stage { WALK, APPROACH, DIG, CUT_STEP, DESCEND, RESTORE, FINISH }
    private Stage stage = Stage.WALK;

    TreasureDig(Tasks tasks, BlockPos surface, BlockPos stand, boolean wet) {
        this.tasks = tasks;
        this.top = wet ? surface.below() : surface;
        this.stand = stand;
        this.wet = wet;
    }

    static int stock(EntityPlayerMPFake p) {
        int count = 0;
        for (var s : p.getInventory().getNonEquipmentItems())
            if ((s.is(Items.SAND) || s.is(Items.DIRT)) && s.getComponentsPatch().isEmpty()) count += s.getCount();
        return count;
    }

    @Override String name() { return "checking the shore for buried treasure"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || !p.onGround() || p.isInLiquid() || !VillageFinds.allowed(p, tasks.claims(), top)
                || tasks.claims().nearSettlement(top)) return fail("unsafe shore");
        var bank = step ? stand.below() : stand;
        if (stage == Stage.WALK) {
            if (looted) return null;
            stage = Stage.APPROACH;
            return new Walk(stand, .18);
        }
        if (stage == Stage.CUT_STEP || stage == Stage.DESCEND || stage == Stage.RESTORE)
            return access(p);
        if (!p.blockPosition().equals(bank)) return fail("left the bank");
        if (stage == Stage.APPROACH) {
            stage = Stage.DIG;
            return new Approach(Vec3.atBottomCenterOf(bank).lerp(Vec3.atBottomCenterOf(top.atY(bank.getY())), .31));
        }
        if (looted || refilling && depth <= 1 && stage != Stage.FINISH) return leave();
        if (refilling && depth == 0) return fail("no accessible treasure");
        var pos = top.below(depth);
        // Aim away from the near lip, which can hide the middle of a deeper face.
        var point = Vec3.atCenterOf(pos).add((top.getX() - stand.getX()) * .25, .49,
                (top.getZ() - stand.getZ()) * .25);
        var fluids = wet ? ClipContext.Fluid.NONE : ClipContext.Fluid.ANY;
        if (!VillageFinds.allowed(p, tasks.claims(), pos)
                || !Sight.hits(Sight.ray(p, point, 5, fluids), pos)
                    && !Sight.hits(Sight.ray(p, Vec3.atCenterOf(pos), 5, fluids), pos))
            return fail("no clear dig face at " + pos.toShortString() + " in " + stage);
        var state = p.level().getBlockState(pos);
        if (!refilling && state.is(Blocks.CHEST)) {
            if (UseBlock.aim(p, pos, false) == null) return fail("chest out of reach");
            var loot = StructureChest.plan(StructureLoot.BURIED_TREASURE, p, tasks, pos);
            if (loot != null) return loot;
            return fail("leave unverified chest alone");
        }
        // Replacing the cut on a miss requires interaction with its supporting
        // cell. Check permissions there without reading the concealed block.
        if (!refilling && TreasureFinds.shore(state) && stock(p) > depth + (step ? 1 : 0)
                && VillageFinds.allowed(p, tasks.claims(), pos.below())) {
            if (depth < TreasureSite.maxDepth(wet, step)
                    && tasks.claims().acquire(p, pos, this) && Sight.aim(p, pos, point) != null)
                return new BlockCut(pos, point);
            if (!wet && depth == 2 && !step && stock(p) >= 4) {
                // Reach the third layer by carving a side step from another dry
                // stance. Never break the worker's support or drop into the dig.
                var back = stand.offset(stand.subtract(top.above()));
                if (VillageFinds.allowed(p, tasks.claims(), back.below()) && TreasureFinds.bank(p, back.below())
                        && tasks.claims().acquire(p, stand.below(), this)) {
                    landing = back;
                    stage = Stage.CUT_STEP;
                    return new Walk(landing, .16);
                }
            }
        }
        refilling = true;
        if (depth == 0 || !state.getFluidState().isEmpty() || !(BlockCut.ground(state) || state.is(Blocks.GRAVEL)))
            return fail("no safe refill face");
        if (!wet && depth == 1 && stage != Stage.FINISH) return leave();
        return new Fill(pos.above());
    }

    /** It cuts its own step and fills it in again on the way back. */
    @Override public boolean leavesHoles() { return stage != Stage.WALK; }

    private Skill leave() {
        if (step) {
            stage = Stage.RESTORE;
            return new Walk(landing, .16, true);
        }
        if (looted) return null;
        stage = Stage.FINISH;
        return new Walk(stand, .16);
    }

    private Skill access(EntityPlayerMPFake p) {
        var stair = stand.below();
        if (!p.blockPosition().equals(landing) || !VillageFinds.allowed(p, tasks.claims(), stair)
                || !tasks.claims().acquire(p, stair, this)) return fail("lost access to the bank");
        if (stage == Stage.CUT_STEP) {
            if (!TreasureFinds.bank(p, stair)) return fail("bank changed");
            stage = Stage.DESCEND;
            return new BlockCut(stair, Vec3.atCenterOf(stair).add(0, .49, 0));
        }
        if (stage == Stage.RESTORE) {
            step = false;
            stage = Stage.WALK;
            return new Fill(stair);
        }
        var floor = stair.below();
        if (!VillageFinds.allowed(p, tasks.claims(), floor)
                || !Sight.hits(Sight.soil(p, Vec3.atCenterOf(floor).add(0, .49, 0)), floor)
                || !BlockCut.ground(p.level().getBlockState(floor))) return fail("no dry step");
        step = true;
        stage = Stage.APPROACH;
        return new Walk(stair, .16, true);
    }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child instanceof BlockCut && stage == Stage.DIG) depth++;
        if (child instanceof VillageSupplies) looted = true;
        if (child instanceof Fill && stage != Stage.WALK) depth--;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
    }

    private static final class Approach implements Skill {
        final Vec3 goal;
        int ticks;
        Approach(Vec3 goal) { this.goal = goal; }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            // Both points must stay on the same witnessed footing. Sneak along
            // it, since a full path search quite rightly rejects the shaft.
            if (++ticks > 35 || !Farm.ready(p) || !p.onGround()
                    || !p.blockPosition().equals(BlockPos.containing(goal))) return Outcome.FAILED;
            var delta = goal.subtract(p.position());
            var distance = delta.horizontalDistance();
            var inputs = Survival.inputs(p);
            if (distance <= .07) {
                inputs.stopMovement().setSneaking(true);
                return p.getDeltaMovement().horizontalDistance() <= .03 ? Outcome.SUCCESS : Outcome.RUNNING;
            }
            inputs.setSneaking(true);
            EndMove.steer(p, delta, (float) Math.min(.75, distance * 3));
            return Outcome.RUNNING;
        }
        @Override public String detail() { return "approaching the dig from the side"; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement().setSneaking(false); }
    }

    private final class Fill implements Skill {
        final BlockPos pos;
        Fill(BlockPos pos) { this.pos = pos; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (!Farm.ready(p) || !p.onGround() || !VillageFinds.allowed(p, tasks.claims(), pos)
                    || !tasks.claims().acquire(p, pos, TreasureDig.this) || Place.occupied(p, pos)
                    || p.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))) return Outcome.FAILED;
            var bag = p.getInventory();
            for (var item : new net.minecraft.world.item.Item[]{Items.SAND, Items.DIRT}) {
                for (int i = 0; i < 36; i++) {
                    var s = bag.getItem(i);
                    if (!s.is(item) || !s.getComponentsPatch().isEmpty()) continue;
                    if (!Craft.select(p, i)) return Outcome.FAILED;
                    var below = pos.below();
                    var hit = Sight.aim(p, below, Vec3.atCenterOf(below).add(0, .49, 0));
                    if (hit == null || hit.getDirection() != Direction.UP || !(p.level().getBlockState(pos).isAir()
                            || wet && p.level().getBlockState(pos).is(Blocks.WATER)))
                        return Outcome.FAILED;
                    int count = bag.countItem(item);
                    boolean sneak = p.isShiftKeyDown();
                    try {
                        Survival.inputs(p).setSneaking(true);
                        UseBlock.click(p, hit);
                    } finally {
                        Survival.inputs(p).setSneaking(sneak);
                    }
                    return bag.countItem(item) == count - 1 && p.level().getBlockState(pos).is(item == Items.SAND
                            ? Blocks.SAND : Blocks.DIRT) ? Outcome.SUCCESS : Outcome.FAILED;
                }
            }
            return Outcome.FAILED;
        }
        @Override public String detail() { return "refilling sand"; }
        @Override public void stop(EntityPlayerMPFake p) {}
    }
}
