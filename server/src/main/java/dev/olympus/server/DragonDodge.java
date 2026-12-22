package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Sprint out of visible breath before its grace period ends. Only cross verified level End stone. */
final class DragonDodge {
    enum Result { CLEAR, MOVING, UNSAFE }
    private static final int MAX_LANE = 8;
    private Direction direction;
    private int moving, braking;

    Result tick(EntityPlayerMPFake p) {
        var clouds = new ArrayList<AreaEffectCloud>();
        p.level().getEntities(EntityTypeTest.forClass(AreaEffectCloud.class), p.getBoundingBox().inflate(12, 1, 12),
                c -> c.isAlive() && c.getY() >= p.getY() - 1 && c.getY() <= p.getY() + 1.8
                        && seen(p, c.getBoundingBox().getCenter()), clouds, 5);
        if (clouds.size() > 4) return Result.UNSAFE;
        var start = p.blockPosition();
        if (margin(clouds, p.position()) >= 0) {
            moving = 0;
            direction = null;
            if (braking > 0) {
                braking--;
                return Result.MOVING;
            }
            return Result.CLEAR;
        }
        if (++moving > 50 || Math.abs(p.getY() - start.getY()) > 0.01) return Result.UNSAFE;
        if (direction == null || !lane(p, start, direction, 2)) {
            direction = escape(p, start, clouds);
            if (direction == null) return Result.UNSAFE;
        }
        var destination = Vec3.atBottomCenterOf(start.relative(direction, 2));
        var delta = destination.subtract(p.position());
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        Survival.inputs(p).look(yaw, 35).setStrafing(0).setForward(1).setSprinting(true);
        p.setYHeadRot(yaw);
        braking = 5;
        return Result.MOVING;
    }

    private static Direction escape(EntityPlayerMPFake p, BlockPos start, List<AreaEffectCloud> clouds) {
        double initial = margin(clouds, p.position());
        for (int length = 1; length <= MAX_LANE; length++) {
            for (var dir : Direction.Plane.HORIZONTAL) {
                if (margin(clouds, Vec3.atBottomCenterOf(start.relative(dir))) < initial
                        || margin(clouds, Vec3.atBottomCenterOf(start.relative(dir, length))) < 0) continue;
                if (lane(p, start, dir, length + 1)) return dir;
            }
        }
        return null;
    }

    private static double margin(List<AreaEffectCloud> clouds, Vec3 at) {
        double nearest = Double.POSITIVE_INFINITY;
        for (var c : clouds) nearest = Math.min(nearest, c.position().subtract(at).horizontalDistance() - c.getRadius() - 1.5);
        return nearest;
    }

    private static boolean lane(EntityPlayerMPFake p, BlockPos start, Direction dir, int cells) {
        for (int i = 1; i <= cells; i++) {
            var step = start.relative(dir, i);
            var floor = step.below();
            var hit = Sight.ray(p, Vec3.atBottomCenterOf(step).add(0, -0.025, 0));
            if (!Sight.hits(hit, floor) || hit.getDirection() != Direction.UP
                    || !p.level().getBlockState(floor).is(Blocks.END_STONE)
                    || !Protection.permits(p, step) || !seen(p, Vec3.atCenterOf(step))
                    || !seen(p, Vec3.atCenterOf(step.above()))) return false;
        }
        return true;
    }

    private static boolean seen(EntityPlayerMPFake p, Vec3 point) {
        var ray = Sight.ray(p, point);
        return ray != null && ray.getType() == HitResult.Type.MISS;
    }
}
