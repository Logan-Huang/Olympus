package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Back onto the block that carries the body, when most of it hangs over a hole or over lava. Done from a crouch, which
 * holds a player on the edge. Work in a pit can end like that, and nothing plans a way from there.
 */
final class Foothold implements Skill {
    private static final int LIMIT = 80;
    /** Half the width of a body, less a hair, and what it climbs without a jump. */
    private static final double HALF = 0.299, STEP = 0.6;
    /** How far from the middle of the block a body may stay, alone and with somebody else on it. Two have room from corner to corner. */
    private static final double MIDDLE = 0.12, SHARED = 0.3;
    private final BlockPos cell;
    private int ticks;

    private Foothold(BlockPos cell) { this.cell = cell; }

    /** Null when the block under the middle of the body carries it, or nothing that does has room for a body. */
    static Foothold needed(EntityPlayerMPFake p) {
        if (!p.onGround() || p.isInLiquid()) return null;
        var cell = under(p.level(), p.position());
        return cell == null || cell.equals(p.blockPosition()) ? null : new Foothold(cell);
    }

    /** Whether this player hangs on the edge of that block, and nothing nearer to the middle of the body carries them. */
    static boolean hangsOn(Player p, BlockPos block) {
        if (!p.onGround() || p.isInLiquid() || p.isSpectator()) return false;
        var cell = under(p.level(), p.position());
        return cell != null && cell.below().equals(block) && !cell.equals(p.blockPosition());
    }

    /** Whether a body at this offset from the middle of its block has come far enough. In the exact middle it would push a mate off the other side. */
    static boolean stands(double dx, double dz, boolean shared) { return shared ? Math.max(Math.abs(dx), Math.abs(dz)) <= SHARED : Math.hypot(dx, dz) <= MIDDLE; }

    /** Somebody else stands on this block as well. One look at the players of the world. */
    private static boolean shared(EntityPlayerMPFake p, BlockPos cell) {
        return p.level().players().stream().anyMatch(mate -> mate != p && mate.onGround() && !mate.isSpectator() && Math.abs(mate.getY() - p.getY()) <= STEP
                && cell.equals(under(p.level(), mate.position())));
    }

    /** The block it goes back onto. */
    BlockPos block() { return cell.below(); }

    /** The cell to stand in on the block that carries a body at this place, the one nearest to its middle, or null. At most four cells. */
    static BlockPos under(BlockGetter level, Vec3 at) {
        var middle = BlockPos.containing(at);
        if (carries(level, middle, at.y)) return middle;
        BlockPos best = null;
        for (int x = (int) Math.floor(at.x - HALF); x <= (int) Math.floor(at.x + HALF); x++)
            for (int z = (int) Math.floor(at.z - HALF); z <= (int) Math.floor(at.z + HALF); z++) {
                var pos = new BlockPos(x, middle.getY(), z);
                if (carries(level, pos, at.y) && (best == null || flat(at, pos) < flat(at, best))) best = pos;
            }
        return best;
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

    /** Something ends at this height in the cell, or right below it, and a body has room on it. The lower half of a stair is in the
     * same cell as the feet, and from there it is one step up onto the rest. */
    private static boolean carries(BlockGetter level, BlockPos pos, double feet) {
        var own = level.getBlockState(pos).getCollisionShape(level, pos);
        if (!free(level, pos.above())) return false;
        if (own.isEmpty()) return ends(level.getBlockState(pos.below()).getCollisionShape(level, pos.below()), feet - pos.getY() + 1);
        return ends(own, feet - pos.getY()) && pos.getY() + own.max(Direction.Axis.Y) - feet <= STEP && free(level, pos.above(2));
    }

    private static boolean ends(VoxelShape shape, double height) {
        return shape.toAabbs().stream().anyMatch(box -> Math.abs(box.maxY - height) < 0.01);
    }

    private static boolean free(BlockGetter level, BlockPos pos) { return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty(); }

    private static double flat(Vec3 at, BlockPos pos) { return Vec3.atBottomCenterOf(pos).subtract(at).horizontalDistance(); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p);
        if (++ticks > LIMIT || !p.isAlive() || p.isInLiquid()) return Outcome.FAILED;
        inputs.setSneaking(true);
        var way = Vec3.atBottomCenterOf(cell).subtract(p.position()).horizontal();
        if (!stands(way.x, way.z, shared(p, cell))) {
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
