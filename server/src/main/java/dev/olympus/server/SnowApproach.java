package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** A snow layer can hide the foot of a witnessed trunk from uphill. This permits
 * a closer look on foot only. The covered log is never inspected here. */
final class SnowApproach {
    private SnowApproach() {}

    static boolean toward(EntityPlayerMPFake p, Claims claims, Gather owner, BlockPos column, BlockPos target, int ticks) {
        if (!inRange(p.position(), column, target, ticks) || p.level() != p.level().getServer().overworld()
                || !Farm.ready(p) || p.isInPowderSnow) return false;
        // On the server thread the exact key must already exist before checking its owner.
        boolean held = claims.inUse(p, column) && claims.acquire(p, column, owner);
        return screened(column, held,
                pos -> Protection.permits(p, pos) && !claims.building(pos) && !claims.inYard(pos),
                () -> Sight.ray(p, Vec3.atCenterOf(column), Sight.RANGE, ClipContext.Fluid.ANY),
                p.level()::getBlockState);
    }

    static boolean inRange(Vec3 feet, BlockPos column, BlockPos target, int ticks) {
        if (ticks < 1 || ticks >= 120 || column == null || !column.equals(target) || column.getY() > feet.y) return false;
        double distance = Vec3.atCenterOf(column).subtract(feet).horizontalDistanceSqr();
        return distance > 8 * 8 && distance <= Sight.RANGE * Sight.RANGE;
    }

    static boolean screened(BlockPos column, boolean held, Predicate<BlockPos> permitted,
                            Supplier<BlockHitResult> ray, Function<BlockPos, BlockState> observed) {
        if (!held || !permitted.test(column)) return false;
        var hit = ray.get();
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return false;
        var at = hit.getBlockPos();
        return !at.equals(column) && permitted.test(at) && observed.apply(at).is(Blocks.SNOW);
    }
}
