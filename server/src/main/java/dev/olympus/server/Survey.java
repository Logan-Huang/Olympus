package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Bounded eye-level scan. One sweep takes 60 ticks, 34 short rays per tick. */
final class Survey {
    private static final int[] PITCHES = {70, 50, 30, 17, 9, 4, 0, -5, -10, -15, -20, -27, -38, -55, -68, -80, -89};
    private final Set<BlockPos> logs = new HashSet<>();
    private final Set<BlockPos> leaves = new HashSet<>();
    private final Set<BlockPos> tables = new HashSet<>();
    private int yaw;

    boolean tick(EntityPlayerMPFake player) {
        var eye = player.getEyePosition();
        var input = Survival.inputs(player);
        for (int i = 0; i < 2 && yaw < 360; i++, yaw += 3) {
            input.look(yaw, 0);
            player.setYHeadRot(yaw);
            for (int pitch : PITCHES) {
                int range = pitch >= -10 && pitch <= 4 ? 56 : Sight.RANGE;
                var hit = Sight.ray(player, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(range)), range);
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos().immutable();
                var state = player.level().getBlockState(pos);
                if (state.is(BlockTags.OVERWORLD_NATURAL_LOGS)
                        && state.getOptionalValue(BlockStateProperties.AXIS).orElse(null) == net.minecraft.core.Direction.Axis.Y) {
                    logs.add(pos);
                } else if (state.is(BlockTags.LEAVES)
                        && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)) {
                    leaves.add(pos);
                } else if (state.is(Blocks.CRAFTING_TABLE)) {
                    tables.add(pos);
                }
            }
        }
        return yaw >= 360;
    }

    BlockPos nearestFoliage(EntityPlayerMPFake player) {
        return leaves.stream().filter(pos -> player.distanceToSqr(Vec3.atCenterOf(pos)) > 16)
                .min(Comparator.comparingDouble(pos -> player.distanceToSqr(Vec3.atCenterOf(pos)))).orElse(null);
    }

    void lookAgain() {
        yaw = 0;
        logs.clear();
        // A nearby branch can hide the crown once we walk underneath. Retain witnessed foliage only.
        if (leaves.size() > 1024) leaves.clear();
    }

    List<BlockPos> trees(EntityPlayerMPFake player) {
        return logs.stream().filter(pos -> Protection.permits(player, pos) && Sight.sees(player, pos))
                .filter(pos -> !logs.contains(pos.below()) || !Sight.sees(player, pos.below()))
                .filter(pos -> leaves.stream().anyMatch(leaf -> leaf.getY() >= pos.getY()
                        && leaf.getY() <= pos.getY() + 8 && Math.abs(leaf.getX() - pos.getX()) <= 2
                        && Math.abs(leaf.getZ() - pos.getZ()) <= 2))
                .sorted(Comparator.comparingDouble(pos -> player.position().distanceToSqr(Vec3.atCenterOf(pos))))
                .toList();
    }

    List<BlockPos> tables(EntityPlayerMPFake player) {
        return tables.stream().filter(pos -> Protection.permits(player, pos) && Sight.sees(player, pos))
                .sorted(Comparator.comparingDouble(pos -> player.position().distanceToSqr(Vec3.atCenterOf(pos))))
                .toList();
    }
}
