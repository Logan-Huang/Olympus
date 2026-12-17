package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Inspect the first visible surface only. Never cause a chunk load while looking. */
final class Sight {
    static final int RANGE = 20;

    private Sight() {}

    static BlockHitResult ray(ServerPlayer player, Vec3 to) {
        return ray(player, to, RANGE);
    }

    static BlockHitResult ray(ServerPlayer player, Vec3 to, int range) {
        var level = player.level();
        var eye = player.getEyePosition();
        if (eye.distanceToSqr(to) > (range + 1) * (range + 1) || range > 56) return null;
        var from = BlockPos.containing(eye);
        var end = BlockPos.containing(to);
        for (int x = Math.min(from.getX(), end.getX()) >> 4; x <= Math.max(from.getX(), end.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), end.getZ()) >> 4; z <= Math.max(from.getZ(), end.getZ()) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return null;
            }
        }
        return level.clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
    }

    static boolean sees(ServerPlayer player, BlockPos pos) {
        return hits(ray(player, Vec3.atCenterOf(pos)), pos);
    }

    static boolean hits(BlockHitResult hit, BlockPos expected) {
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(expected)
                && !hit.isInside();
    }

    /** Return the authoritative hit under the crosshair, including reach and entity obstruction. */
    static BlockHitResult aim(EntityPlayerMPFake player, BlockPos target, Vec3 point) {
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)
                || !hits(ray(player, point), target)) return null;
        Survival.inputs(player).lookAt(point);
        player.setYHeadRot(player.getYRot());
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1).scale(Math.min(4.5, player.blockInteractionRange())));
        var hit = ray(player, end);
        if (!hits(hit, target)) return null;
        var box = new AABB(eye, hit.getLocation()).inflate(0.5);
        for (var other : player.level().getEntities(player, box, Entity::isPickable)) {
            var bounds = other.getBoundingBox().inflate(other.getPickRadius());
            if (bounds.contains(eye) || bounds.clip(eye, hit.getLocation()).isPresent()) return null;
        }
        return hit;
    }
}
