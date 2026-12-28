package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Swim first, then seal the visible upstream sheet. If water persists in a
 * blind rock cut, open a dry ledge one block above the current. */
final class MineFlood {
    private BlockPos feet;
    private int still;
    private BlockPos column;
    private int lastWet, wetTicks;
    private int paid;
    private BlockPos ledge;
    private Excavate cut;
    private int cuts;
    private boolean lifting;
    private boolean raised;

    void reset(EntityPlayerMPFake p) {
        stopCut(p);
        feet = null;
        still = 0;
        // Swimming can lift the player clear of a falling sheet for a
        // few ticks without reaching land. Never continue a cut during
        // that gap. Keep the same spending limits until the player lands.
        if (!sameColumn(p) || p.onGround() && !p.isInLiquid()) {
            column = null;
            wetTicks = paid = cuts = 0;
            raised = false;
        }
    }

    private boolean sameColumn(EntityPlayerMPFake p) {
        return column != null && p.tickCount - lastWet <= 15
                && p.getBlockX() == column.getX() && p.getBlockZ() == column.getZ()
                && Math.abs(p.getBlockY() - column.getY()) <= 2;
    }

    private void stopCut(EntityPlayerMPFake p) {
        if (cut != null) cut.stop(p);
        cut = null;
        ledge = null;
        lifting = false;
    }

    /** Long enough for both seals and the ledge. */
    static final int PATIENCE = 300;

    /** A flooded cut under natural rock is for this. In a pit under the sky it does nothing. */
    static boolean concerns(EntityPlayerMPFake p, Claims claims) {
        var feet = p.blockPosition();
        if (p.level() != p.level().getServer().overworld() || feet.getY() >= 62 || !Protection.permits(p, feet)
                || claims.inYard(feet) || claims.building(feet)) return false;
        var roof = Sight.ray(p, p.getEyePosition().add(0, 2, 0));
        return roof != null && Sight.hits(roof, roof.getBlockPos()) && rock(p, roof.getBlockPos());
    }

    boolean escape(EntityPlayerMPFake p, Claims claims) {
        if (!sameColumn(p)) {
            if (p.tickCount - lastWet > 15) {
                paid = cuts = 0;
                raised = false;
            }
            column = p.blockPosition().immutable();
            wetTicks = 0;
        }
        lastWet = p.tickCount;
        wetTicks++;
        if (!p.blockPosition().equals(feet)) {
            stopCut(p);
            feet = p.blockPosition().immutable();
            still = 0;
        }
        still++;
        // A bobbing swimmer never holds one feet block for sixty ticks.
        // Look for a seal on the upstroke, but only dig from a stable cell.
        boolean bobbing = still < 60 && wetTicks >= 60 && paid < 2 && wetTicks % 5 == 0;
        if (!bobbing && (still < 60 || ledge == null && still % 20 != 0)) return false;
        if (p.isUsingItem() || p.level() != p.level().getServer().overworld() || p.getBlockY() >= 62
                || !Protection.permits(p, feet) || claims.inYard(feet) || claims.building(feet)) {
            stopCut(p);
            return false;
        }
        if (ledge != null) return step(p, claims);
        var roof = Sight.ray(p, p.getEyePosition().add(0, 2, 0));
        if (roof == null || !Sight.hits(roof, roof.getBlockPos()) || !Protection.permits(p, roof.getBlockPos())
                || claims.building(roof.getBlockPos()) || !rock(p, roof.getBlockPos())) return false;
        if (paid < 2 && seal(p, claims)) return true;
        if (still < 140 || cuts >= cutLimit() || Excavate.pick(p, Blocks.STONE.defaultBlockState()) < 0) return false;
        // With a low roof, the swimmer can breathe while water still
        // covers the whole next tread. Raise the swimmer before cutting
        // sideways, or that new side pocket immediately floods as well.
        var water = Sight.ray(p, Vec3.atCenterOf(feet), 3, ClipContext.Fluid.ANY);
        if (!raised && !p.onGround() && Sight.hits(water, feet.above()) && roof.getBlockPos().equals(feet.above(2))
                && p.level().getBlockState(feet.above()).is(Blocks.WATER)) {
            ledge = feet.above(2);
            lifting = true;
            return step(p, claims);
        }
        for (var dir : Direction.Plane.HORIZONTAL) {
            var base = feet.relative(dir);
            // See the very top of the side face above the stream. A ray
            // any deeper can catch the upper block instead when pinned.
            var face = Vec3.atCenterOf(base).subtract(dir.getUnitVec3().scale(0.499)).add(0, 0.45, 0);
            if (!naturalFace(p, claims, base, face)) continue;
            var next = base.above();
            if (!Protection.permits(p, next) || claims.building(next) || claims.inYard(next)) continue;
            var hit = Sight.ray(p, lip(next), 3, ClipContext.Fluid.ANY);
            if (hit != null && hit.getType() == HitResult.Type.MISS && p.level().getBlockState(next).isAir()) {
                ledge = next; // Prefer a dry tread that only needs headroom.
                break;
            }
            if (ledge == null && Sight.hits(hit, next) && rock(p, next)) ledge = next;
        }
        return ledge != null && step(p, claims);
    }

    private boolean seal(EntityPlayerMPFake p, Claims claims) {
        String material = null;
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            if (!Place.permittedItem(stack)) continue;
            if (stack.is(Blocks.COBBLESTONE.asItem()) || stack.is(Blocks.COBBLED_DEEPSLATE.asItem())
                    || stack.is(Blocks.DIRT.asItem())) {
                material = FieldTools.id(stack);
                break;
            }
        }
        if (material == null) return false;
        // Behind a stopped sheet the water can come over the seal, into the cell with the head.
        for (int up = 0; up <= 1; up++) for (var direction : Direction.Plane.HORIZONTAL) {
            var pos = feet.relative(direction).above(up);
            if (!upstream(p, pos, claims)) continue;
            boolean water = Dams.water(p, pos);
            var seal = new Place(claims, material, pos).sealMineFlow();
            try {
                if (seal.tick(p) != Skill.Outcome.SUCCESS) return false;
                paid++;
                claims.dams.laid(pos, water, p.level().getServer().getTickCount());
                Olympus.LOG.info("event=mine_flow_sealed agent={} at={} block={}",
                        p.getScoreboardName(), pos.toShortString(), material);
                return true;
            } finally {
                seal.stop(p);
            }
        }
        return false;
    }

    // Aim over the sheet of water flowing down a stair, even when the
    // swimmer's eyes are only just above the surface.
    private static Vec3 lip(BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).add(0, .95, 0);
    }

    private int cutLimit() {
        return raised ? 4 : 3;
    }

    private static boolean naturalFace(EntityPlayerMPFake p, Claims claims, BlockPos pos, Vec3 face) {
        return Protection.permits(p, pos) && !claims.building(pos) && !claims.inYard(pos)
                && Sight.hits(Sight.ray(p, face), pos) && rock(p, pos);
    }

    private boolean step(EntityPlayerMPFake p, Claims claims) {
        // A downstair flow can pin a swimmer one block above the tread.
        // Keep swimming there and pay the vanilla airborne mining penalty.
        // Excavate stops if the swimmer moves cells or their eyes go under.
        if (p.onGround()) Survival.inputs(p).start(ActionType.JUMP, null);
        if (cut == null) {
            // Cutting the ceiling makes the swimmer bob, interrupting
            // unfinished cuts. Finish the two dry cells under the lip
            // before raising the stroke. Aim below the overhang.
            var targets = lifting ? new BlockPos[]{ledge}
                    : new BlockPos[]{ledge, ledge.above(), feet.above(2)};
            for (var pos : targets) {
                var aim = !lifting && pos.equals(ledge) ? lip(pos) : Vec3.atBottomCenterOf(pos).add(0, .025, 0);
                var hit = Sight.ray(p, aim, 3, ClipContext.Fluid.ANY);
                if (hit != null && hit.getType() == HitResult.Type.MISS) continue;
                if (cuts >= cutLimit() || !Sight.hits(hit, pos) || !rock(p, pos)
                        || claims.building(pos) || claims.inYard(pos) || !Protection.permits(p, pos)) {
                    stopCut(p);
                    return false;
                }
                cut = Excavate.wetStep(claims, feet, pos, p.level().getBlockState(pos), aim);
                break;
            }
            if (cut == null) {
                Olympus.LOG.info("event=mine_flow_step agent={} at={} cuts={}", p.getScoreboardName(), ledge.toShortString(), cuts);
                stopCut(p);
                return false; // Normal shore checks own the jump and the landing.
            }
        }
        var outcome = cut.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return true;
        if (outcome == Skill.Outcome.FAILED) {
            stopCut(p);
            return false;
        }
        cut.stop(p);
        cut = null;
        cuts++;
        if (lifting) {
            raised = true;
            stopCut(p);
        }
        return true;
    }

    static boolean upstream(EntityPlayerMPFake p, BlockPos target, Claims claims) {
        int up = target.getY() - p.getBlockY();
        var own = p.blockPosition().above(up);
        if (!p.isInWater() || p.isUnderWater() || p.isInLava() || p.isOnFire()
                || up < 0 || up > 1 || target.distManhattan(own) != 1
                || p.getBoundingBox().intersects(new AABB(target)) || !Protection.permits(p, target)
                || claims.inYard(target) || claims.building(target) || Place.occupied(p, target)) return false;
        var state = p.level().getBlockState(target);
        var flow = state.getFluidState();
        // At head height the own water hides everything below its surface. The higher sheet beside it still shows.
        double height = up == 0 ? 0.04 : flow.getHeight(p.level(), target) - 0.03;
        var ray = Sight.ray(p, Vec3.atBottomCenterOf(target).add(0, height, 0), 3, ClipContext.Fluid.ANY);
        if (!Sight.hits(ray, target)) return false;
        var pool = p.level().getFluidState(own);
        return state.is(Blocks.WATER) && !flow.isSource() && !pool.isSource() && !pool.isEmpty()
                && (flow.isFalling() || flow.getAmount() > pool.getAmount());
    }

    static BlockHitResult support(EntityPlayerMPFake p, BlockPos target, Claims claims) {
        for (var side : Direction.values()) {
            var pos = target.relative(side);
            if (!Protection.permits(p, pos) || claims.building(pos) || claims.inYard(pos)) continue;
            var hit = Sight.aim(p, pos, Vec3.atCenterOf(target).add(side.getUnitVec3().scale(0.51)));
            if (hit != null && hit.getDirection() == side.getOpposite() && rock(p, pos)) return hit;
        }
        return null;
    }

    private static boolean rock(EntityPlayerMPFake p, BlockPos seen) {
        return Excavate.stairRock(p.level().getBlockState(seen));
    }
}
