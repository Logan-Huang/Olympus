package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Miners behind each other on one narrow stair. A tread on which somebody stands is not gone: whoever climbs behind them waits until it is free. When a
 * player ordered a house, 16 of 19 known ways home broke in the upper half of the mines, where many come up at once, and after two refusals each miner cut a
 * way of their own there.
 */
final class StairQueue {
    /** Longer than a meal or a stone set into a gap. Who has stood on one tread for so long does not go on by themselves. */
    static final int PATIENCE = 100;
    /** Between two looks lies a round of decisions at most. */
    private static final int LOOK = 40;

    private UUID ahead;
    private BlockPos stood;
    private int since, seen;

    /** False once this one has stood in the same place for too long. */
    boolean waits(UUID who, BlockPos at, int now) {
        if (!who.equals(ahead) || !at.equals(stood) || now - seen > LOOK) {
            ahead = who;
            stood = at.immutable();
            since = now;
        }
        seen = now;
        return now - since < PATIENCE;
    }

    /** A player in view who fills the space over this tread, or null. The same space that a step up needs. */
    static Player on(EntityPlayerMPFake p, BlockPos tread) {
        double x = tread.getX() + 0.5, y = tread.getY(), z = tread.getZ() + 0.5;
        var there = p.level().getEntitiesOfClass(Player.class, new AABB(x - 0.33, y, z - 0.33, x + 0.33, y + 1.8, z + 0.33),
                other -> other != p && other.isAlive() && other.isPushable() && !other.isInvisibleTo(p) && p.hasLineOfSight(other));
        return there.isEmpty() ? null : there.getFirst();
    }

    /** Of two on the same tread the one who is nearer to the next goes first. */
    static boolean first(Vec3 mine, Vec3 other, BlockPos tread) {
        if (!BlockPos.containing(mine).equals(BlockPos.containing(other))) return false;
        var middle = Vec3.atBottomCenterOf(tread);
        return middle.subtract(mine).horizontalDistanceSqr() < middle.subtract(other).horizontalDistanceSqr();
    }
}
