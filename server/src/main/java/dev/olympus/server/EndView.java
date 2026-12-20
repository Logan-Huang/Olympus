package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.VoidSafety.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The agent's view of nearby cells for {@link VoidSafety}. A cell is solid only when an eye ray reaches
 * one of its visible faces, and empty only when a ray reaches its center unobstructed. Partial shapes,
 * hidden cells and unloaded terrain stay unknown. The agent's own placed blocks are remembered.
 */
final class EndView implements VoidSafety.Known {
    static final int RANGE = 12;
    private final EntityPlayerMPFake player;
    private final EndTrail trail;
    private int rays;

    EndView(EntityPlayerMPFake player, EndTrail trail) {
        this.player = player;
        this.trail = trail;
    }

    int rays() { return rays; }

    @Override
    public Cell at(int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        var eye = player.getEyePosition();
        if (eye.distanceToSqr(Vec3.atCenterOf(pos)) > RANGE * RANGE) return trail.own(point(pos)) ? Cell.SOLID : Cell.UNKNOWN;
        var center = Vec3.atCenterOf(pos);
        var direct = ray(center);
        if (direct != null) {
            if (direct.getType() == HitResult.Type.MISS) return Cell.AIR;
            if (Sight.hits(direct, pos)) return state(pos);
        }
        // Try the faces turned toward the eye, a little inside the block so a solid face is struck first.
        for (var axis : Direction.Axis.values()) {
            double offset = eye.get(axis) - center.get(axis);
            if (Math.abs(offset) < 0.5) continue;
            var face = Direction.fromAxisAndDirection(axis, offset > 0 ? Direction.AxisDirection.POSITIVE
                    : Direction.AxisDirection.NEGATIVE);
            for (double[] shift : new double[][]{{0, 0}, {0.3, 0.3}, {-0.3, -0.3}, {0.3, -0.3}, {-0.3, 0.3}}) {
                var point = facePoint(pos, face, shift[0], shift[1]);
                var hit = ray(point);
                if (hit == null) continue;
                if (Sight.hits(hit, pos)) return state(pos);
                if (hit.getType() == HitResult.Type.MISS && shift[0] == 0) {
                    // Reached the face point without striking anything. The cell is open there.
                    return Cell.AIR;
                }
            }
        }
        return trail.own(point(pos)) || trail.stoodOn(point(pos)) ? Cell.SOLID : Cell.UNKNOWN;
    }

    @Override
    public boolean own(int x, int y, int z) { return trail.own(new EndTrail.Point(x, y, z)); }

    static EndTrail.Point point(BlockPos pos) { return new EndTrail.Point(pos.getX(), pos.getY(), pos.getZ()); }

    static BlockPos block(EndTrail.Point point) { return new BlockPos(point.x(), point.y(), point.z()); }

    private Cell state(BlockPos pos) {
        var level = player.level();
        var state = level.getBlockState(pos);
        if (state.isAir()) return Cell.AIR;
        if (state.isCollisionShapeFullBlock(level, pos)) return Cell.SOLID;
        return state.getCollisionShape(level, pos).isEmpty() && state.canBeReplaced() ? Cell.AIR : Cell.UNKNOWN;
    }

    private static Vec3 facePoint(BlockPos pos, Direction face, double u, double v) {
        var center = Vec3.atCenterOf(pos).add(face.getUnitVec3().scale(0.45));
        return switch (face.getAxis()) {
            case X -> center.add(0, u, v);
            case Y -> center.add(u, 0, v);
            case Z -> center.add(u, v, 0);
        };
    }

    private net.minecraft.world.phys.BlockHitResult ray(Vec3 point) {
        rays++;
        return Sight.ray(player, point, Sight.RANGE);
    }
}
