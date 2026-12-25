package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Back onto the block that carries the body, when most of it hangs over a hole or over lava. Done from a crouch, which
 * holds a player on the edge. Work in a pit can end like that, and nothing plans a way from there.
 */
final class Foothold implements Skill {
    private static final int LIMIT = 80;
    private final BlockPos cell;
    private int ticks;

    private Foothold(BlockPos cell) { this.cell = cell; }

    /** Null when the block under the middle of the body carries it, or nothing that does has room for a body. */
    static Foothold needed(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isInLiquid() || carries(p, p.blockPosition())) return null;
        var box = p.getBoundingBox();
        BlockPos best = null;
        for (int x = (int) Math.floor(box.minX + 0.001); x <= (int) Math.floor(box.maxX - 0.001); x++)
            for (int z = (int) Math.floor(box.minZ + 0.001); z <= (int) Math.floor(box.maxZ - 0.001); z++) {
                var pos = new BlockPos(x, p.getBlockY(), z);
                if (!carries(p, pos)) continue;
                if (best == null || flat(p, pos) < flat(p, best)) best = pos;
            }
        return best == null ? null : new Foothold(best);
    }

    /** For the log: a walk ends here before its time, with the middle of the body over no block. At a lodge of the 25th somebody stood over
     * the edge of the water for 9,000 ticks, and nothing told how that had come. */
    static void brokenOff(EntityPlayerMPFake p, String walk) {
        if (!p.onGround() || p.isInLiquid() || !p.level().getBlockState(p.blockPosition().below()).getCollisionShape(p.level(), p.blockPosition().below()).isEmpty()
                || !p.level().getBlockState(p.blockPosition()).getCollisionShape(p.level(), p.blockPosition()).isEmpty()) return;
        Olympus.LOG.info("event=walk_broken_off agent={} at={} walk=\"{}\" speed={}", p.getScoreboardName(),
                String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()), walk,
                String.format(java.util.Locale.ROOT, "%.3f", p.getDeltaMovement().horizontalDistance()));
    }

    private static boolean carries(EntityPlayerMPFake p, BlockPos pos) {
        var level = p.level();
        var under = level.getBlockState(pos.below()).getCollisionShape(level, pos.below());
        return !under.isEmpty() && Math.abs(pos.getY() - 1 + under.max(net.minecraft.core.Direction.Axis.Y) - p.getY()) < 0.01
                && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty();
    }

    private static double flat(EntityPlayerMPFake p, BlockPos pos) {
        return Vec3.atBottomCenterOf(pos).subtract(p.position()).horizontalDistance();
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p);
        if (++ticks > LIMIT || !p.isAlive() || p.isInLiquid()) return Outcome.FAILED;
        inputs.setSneaking(true);
        var way = Vec3.atBottomCenterOf(cell).subtract(p.position()).horizontal();
        if (way.length() > 0.12) {
            Navigator.steer(p, way.normalize(), true);
            return Outcome.RUNNING;
        }
        inputs.stopMovement();
        return p.getDeltaMovement().horizontalDistance() < 0.02 ? Outcome.SUCCESS : Outcome.RUNNING;
    }

    @Override public String detail() { return "stepping back onto firm ground at " + cell.toShortString(); }

    @Override public void stop(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p);
        inputs.stopMovement();
        inputs.setSneaking(false);
    }
}
