package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Only a dry step home over visible powder. Never enter or replace the powder. */
record PowderStep(BlockPos at, Place place) {
    static PowderStep ahead(EntityPlayerMPFake p, Vec3 goal, Claims claims) {
        if (p.getBlockY() < 64 || p.level() != p.level().getServer().overworld()
                || p.isInPowderSnow || p.isInLiquid() || claims.inYard(p.blockPosition())) return null;
        var dir = Direction.getApproximateNearest(goal.x - p.getX(), 0, goal.z - p.getZ());
        var front = toward(p, dir, claims);
        if (front != null) return front;
        // At the end of a paid strip, a branch can overhang the next
        // square. Try the closer flank only while still above powder.
        var floor = p.blockPosition().below();
        if (!Sight.sees(p, floor)) return null;
        var block = p.level().getBlockState(floor);
        if (!block.is(Blocks.COBBLESTONE) && !block.is(Blocks.COBBLED_DEEPSLATE)) return null;
        var side = dir.getClockWise();
        if (goal.subtract(p.position()).dot(side.getUnitVec3()) < 0) side = side.getOpposite();
        return toward(p, side, claims);
    }

    private static PowderStep toward(EntityPlayerMPFake p, Direction dir, Claims claims) {
        var to = p.blockPosition().relative(dir);
        // Our own step can occlude the near half of a one-block lower
        // surface, especially while arriving. Aim near its far edge.
        var aim = Vec3.atBottomCenterOf(to).add(dir.getUnitVec3().scale(0.43)).add(0, -0.01, 0);
        var hit = Sight.ray(p, aim, 4, ClipContext.Fluid.ANY);
        if (hit != null && hit.getType() == HitResult.Type.MISS)
            hit = Sight.ray(p, aim.add(0, -1, 0), 4, ClipContext.Fluid.ANY);
        if (hit != null && hit.getType() == HitResult.Type.MISS)
            hit = Sight.ray(p, aim.add(0, -2, 0), 4, ClipContext.Fluid.ANY);
        if (hit == null || hit.getDirection() != Direction.UP || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return null;
        var at = hit.getBlockPos().above();
        if (!at.equals(to) && !at.equals(to.below()) && !at.equals(to.below(2))
                || !p.level().getBlockState(at.below()).is(Blocks.POWDER_SNOW)) return null;
        String material = LedgeExit.material(p);
        return material != null && support(p, at, claims) != null
                ? new PowderStep(at, new Place(claims, material, at).powderStep()) : null;
    }

    static BlockHitResult support(EntityPlayerMPFake p, BlockPos at, Claims claims) {
        if (!Protection.permits(p, at) || !Protection.permits(p, at.below())
                || claims.building(at) || claims.building(at.below()) || claims.inYard(at)
                || !p.onGround() || p.isInPowderSnow || p.isInLiquid()) return null;
        var direction = Vec3.atLowerCornerOf(at.atY(p.getBlockY()).subtract(p.blockPosition()));
        var hit = Sight.aim(p, at.below(), Vec3.atBottomCenterOf(at).add(direction.scale(0.43)).add(0, -0.01, 0));
        if (hit == null || hit.getDirection() != Direction.UP
                || !p.level().getBlockState(at.below()).is(Blocks.POWDER_SNOW)
                || !p.level().getBlockState(at).isAir()) return null;
        var view = new NavigationTerrain(p, false);
        double x = at.getX() + 0.5, z = at.getZ() + 0.5;
        return view.clear(x, at.getY() + 1.1, z) && view.clear(x, at.getY() + 2.85, z) ? hit : null;
    }
}
