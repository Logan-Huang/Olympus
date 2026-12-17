package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** A bounded direct walk. No path search, steering through walls or automatic recovery. */
final class Follow {
    enum Result { WALKING, NEARBY, LOST, UNSAFE, STUCK, TIMEOUT }

    private final UUID target;
    private final String name;
    private Vec3 checkpoint;
    private int movingTicks;
    private int ticks;

    Follow(EntityPlayerMPFake walker, ServerPlayer target) {
        if (!visible(walker, target)) {
            throw new IllegalStateException("Choose another visible player within 32 blocks");
        }
        this.target = target.getUUID();
        this.name = target.getGameProfile().name();
        this.checkpoint = walker.position();
    }

    String name() {
        return name;
    }

    Result tick(EntityPlayerMPFake walker) {
        var controls = Survival.inputs(walker);
        controls.stopMovement(); // Never carry forward an input after an invalidated observation.
        if (++ticks > 20 * 60 * 5) return Result.TIMEOUT;
        var goal = walker.level().getServer().getPlayerList().getPlayer(target);
        if (!visible(walker, goal)) return Result.LOST;

        Vec3 delta = goal.position().subtract(walker.position());
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        controls.look(yaw, 0);
        walker.setYHeadRot(yaw);
        if (delta.horizontalDistanceSqr() <= 2.5 * 2.5) {
            movingTicks = 0;
            checkpoint = walker.position();
            return Result.NEARBY;
        }
        if (Math.abs(delta.y) > 0.5 || !canWalk(walker, delta.horizontal().normalize())) return Result.UNSAFE;
        if (++movingTicks >= 40) {
            if (checkpoint.distanceToSqr(walker.position()) < 0.25) return Result.STUCK;
            checkpoint = walker.position();
            movingTicks = 0;
        }
        controls.setForward(1.0F);
        return Result.WALKING;
    }

    private static boolean visible(EntityPlayerMPFake walker, ServerPlayer goal) {
        return goal != null && goal != walker && goal.isAlive() && !goal.isSpectator()
                && !goal.isInvisibleTo(walker) && goal.level() == walker.level()
                && walker.distanceToSqr(goal) <= 32 * 32 && walker.hasLineOfSight(goal);
    }

    private static boolean canWalk(EntityPlayerMPFake walker, Vec3 direction) {
        if (!walker.onGround() || walker.isPassenger() || walker.isSleeping() || walker.isOnFire()
                || walker.isInWater() || walker.isInLava() || walker.getHealth() <= 6
                || walker.getFoodData().getFoodLevel() <= 0) return false;
        var level = walker.level();
        var sweep = walker.getBoundingBox().expandTowards(direction.scale(1.25));
        if (!level.getWorldBorder().isWithinBounds(sweep)) return false;
        // Inspect only exposed footing and clearance immediately under the swept footprint.
        for (var feet : BlockPos.betweenClosed(BlockPos.containing(sweep.getMinPosition()),
                BlockPos.containing(sweep.maxX, sweep.minY, sweep.maxZ))) {
            if (!level.isLoaded(feet) || !clear(level.getBlockState(feet))
                    || !clear(level.getBlockState(feet.above()))) return false;
            var below = feet.below();
            var floor = level.getBlockState(below);
            if (!floor.isCollisionShapeFullBlock(level, below) || floor.is(Blocks.MAGMA_BLOCK)
                    || floor.getBlock().getFriction() > 0.65F) return false;
        }
        return true;
    }

    private static boolean clear(BlockState state) {
        return state.isAir() || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS);
    }
}
