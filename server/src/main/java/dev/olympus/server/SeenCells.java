package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PortalFrame.Seen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Classify cells by one ray each from the eyes, with a per-tick ray budget. A cell is known only through
 * the first surface the ray meets: a block behind another block, or below the ground, stays unknown.
 * Results are kept while the eyes stay put and dropped as soon as they move.
 */
final class SeenCells implements PortalFrame.Known {
    private final EntityPlayerMPFake player;
    private final Map<BlockPos, Seen> seen = new HashMap<>();
    private Vec3 eye;
    private int budget;

    SeenCells(EntityPlayerMPFake player) { this.player = player; }

    /** Start a tick with this many rays. Forget everything if the eyes have moved. */
    void tick(int rays) {
        var now = player.getEyePosition();
        if (eye == null || eye.distanceToSqr(now) > 1e-4) {
            seen.clear();
            eye = now;
        }
        budget = rays;
    }

    void forget() { seen.clear(); }

    boolean spent() { return budget <= 0; }

    @Override public Seen at(int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        var known = seen.get(pos);
        if (known != null) return known;
        if (budget <= 0) return null;
        budget--;
        known = look(pos);
        seen.put(pos, known);
        return known;
    }

    Seen at(BlockPos pos) { return at(pos.getX(), pos.getY(), pos.getZ()); }

    private Seen look(BlockPos pos) {
        if (!Protection.permits(player, pos)) return Seen.UNKNOWN;
        var point = point(pos, player.getEyePosition());
        var hit = Sight.ray(player, point, Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null) return Seen.UNKNOWN;
        if (hit.getType() == HitResult.Type.MISS) return Seen.AIR;
        if (!hit.getBlockPos().equals(pos) || hit.isInside()) return Seen.UNKNOWN;
        var level = player.level();
        var state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) return Seen.FLUID;
        if (state.isCollisionShapeFullBlock(level, pos)) return Seen.SOLID;
        if (state.canBeReplaced() || NavigationTerrain.cover(state)) return Seen.AIR;
        return Seen.OTHER;
    }

    /** Just inside the face turned toward the eyes: the top when looking down, the bottom when looking up. */
    static Vec3 point(BlockPos pos, Vec3 eye) {
        var center = Vec3.atCenterOf(pos);
        if (eye.y > pos.getY() + 1) return center.add(0, 0.499, 0);
        if (eye.y < pos.getY()) return center.add(0, -0.499, 0);
        return EndCut.face(pos, eye);
    }
}
