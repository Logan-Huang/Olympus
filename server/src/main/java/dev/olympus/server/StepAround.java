package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Somebody stands between an agent and the block it wants to use, so it goes to another side of that block. */
final class StepAround {
    static final int LIMIT = 400;

    private final Navigator route = new Navigator();
    private final Set<BlockPos> tried = new HashSet<>();
    private BlockPos side;
    private int ticks, pause;

    /** True while the agent is on its way to another side, or waits for the way to clear. */
    boolean tick(EntityPlayerMPFake p, BlockPos block) {
        if (side == null && !crowded(p, p.getEyePosition(), block)) return false;
        if (++ticks > LIMIT) {
            stop(p);
            return false;
        }
        if (pause > 0) {
            pause--;
            return true;
        }
        if (side == null) {
            side = choose(p, block);
            if (side == null) {
                // Nowhere else to stand just now. People move on.
                tried.clear();
                pause = 20;
                return true;
            }
        }
        var result = route.tick(p, Vec3.atBottomCenterOf(side), 0.4);
        if (result == Navigator.Result.WALKING) return true;
        tried.add(side);
        side = null;
        route.stop(p);
        return crowded(p, p.getEyePosition(), block) || !Sight.sees(p, block);
    }

    /** On its way already, when the block itself may be out of sight for a step or two. */
    boolean walking() { return side != null || pause > 0; }

    void stop(EntityPlayerMPFake p) {
        side = null;
        route.stop(p);
    }

    private BlockPos choose(EntityPlayerMPFake p, BlockPos block) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -1; y <= 1; y++) {
            if (x == 0 && z == 0) continue;
            var feet = block.offset(x, y, z);
            var stand = Vec3.atBottomCenterOf(feet);
            double far = p.position().distanceToSqr(stand);
            if (far >= nearest || tried.contains(feet) || !open(p, feet) || open(p, feet.below())) continue;
            var body = new AABB(stand.x - 0.3, stand.y, stand.z - 0.3, stand.x + 0.3, stand.y + 1.8, stand.z + 0.3);
            if (!p.level().getEntities(p, body, Entity::isPickable).isEmpty()
                    || crowded(p, stand.add(0, p.getEyeHeight(), 0), block)) continue;
            best = feet;
            nearest = far;
        }
        return best;
    }

    /** Only what the agent can see from here counts as room. The route itself still checks every step. */
    private static boolean open(EntityPlayerMPFake p, BlockPos cell) {
        var hit = Sight.ray(p, Vec3.atCenterOf(cell), Sight.RANGE);
        return hit != null && (hit.getType() == HitResult.Type.MISS
                || hit.getBlockPos().equals(cell) && NavigationTerrain.cover(p.level().getBlockState(cell)));
    }

    /** The same allowance as {@link Sight#aim}: a body in the line takes the click. */
    private static boolean crowded(EntityPlayerMPFake p, Vec3 eye, BlockPos block) {
        var point = Vec3.atCenterOf(block);
        for (var other : p.level().getEntities(p, new AABB(eye, point).inflate(0.5), Entity::isPickable)) {
            var bounds = other.getBoundingBox().inflate(other.getPickRadius());
            if (bounds.contains(eye) || bounds.clip(eye, point).isPresent()) return true;
        }
        return false;
    }
}
