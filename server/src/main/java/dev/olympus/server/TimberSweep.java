package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** Walk the visible ground below the branches we actually cut. Merging and
 * falling out of view can hide a drop, but never authorize a new entity ID. */
final class TimberSweep {
    private static final int[][] RING = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}, {-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
    private final List<Vec3> branches = new ArrayList<>();
    private final List<Vec3> ring = new ArrayList<>();
    private final int deadline;
    private Vec3 goal;
    /** The side being looked at, and the ticks spent on the way to it. */
    private int approach, side, way;
    private int probes;

    TimberSweep(EntityPlayerMPFake p, BlockPos target, Treetops.Tree tree) {
        var terrain = new NavigationTerrain(p, true).onFoot();
        if (tree != null) {
            var ends = new LinkedHashSet<NavigationRoute.Cell>();
            for (var pos : tree.cut) if (!tree.trunk(pos))
                ends.add(new NavigationRoute.Cell(pos.getX(), pos.getZ()));
            // Spend the same twelve branch probes on outer limbs first.
            var root = tree.root;
            ends.stream().sorted(Comparator.comparingDouble(cell ->
                    -Math.hypot(cell.x() - root.getX(), cell.z() - root.getZ())))
                    .limit(12).forEach(cell -> add(branches, p, terrain, cell));
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            add(ring, p, terrain, new NavigationRoute.Cell(target.getX() + dx, target.getZ() + dz));
        }
        var from = p.position();
        ring.sort(Comparator.comparingDouble(point -> -point.distanceToSqr(from)));
        deadline = 175 + Math.min(144, branches.size() * 18);
        Olympus.LOG.info("event=timber_lookout agent={} at={} branches={} stances={}",
                p.getGameProfile().name(), target.toShortString(), branches.size(), ring.size());
    }

    private static void add(List<Vec3> choices, EntityPlayerMPFake p, NavigationTerrain terrain,
                            NavigationRoute.Cell cell) {
        var floor = terrain.at(cell);
        if (floor.usable() && Math.abs(floor.y() - p.getY()) <= 1.1)
            choices.add(new Vec3(cell.x() + .5, floor.y(), cell.z() + .5));
    }

    int deadline() { return deadline; }

    static boolean lookBeforeRing(boolean supply, boolean nursery, int age, int deadline) {
        // Give the ordinary column checks through tick 65 first and leave time for a real pickup.
        return nursery ? age > 65 && age <= deadline - 32 : supply && age == deadline - 32;
    }

    /** One ring around the cut trunk at each of at most four heights below the cut. */
    static BlockPos nurseryRay(BlockPos root, BlockPos cut, int probe) {
        if (root.getX() != cut.getX() || root.getZ() != cut.getZ() || probe >= 4 * RING.length) return null;
        int y = cut.getY() - 1 - probe / RING.length;
        if (y <= root.getY()) return null;
        var side = RING[probe % RING.length];
        return new BlockPos(root.getX() + side[0], y, root.getZ() + side[1]);
    }

    static BlockPos nurseryObstacle(BlockPos root, BlockPos cut, BlockHitResult hit) {
        if (hit == null || hit.isInside() || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = hit.getBlockPos();
        return pos.getY() > root.getY() && pos.getY() < cut.getY()
                && Math.abs(pos.getX() - root.getX()) <= 1 && Math.abs(pos.getZ() - root.getZ()) <= 1 ? pos : null;
    }

    /** A ray picks the first visible obstacle, never a presumed stack or a hidden support. */
    boolean reveal(EntityPlayerMPFake p, BlockPos root, BlockPos cut, LeafShake leaves) {
        if (!p.onGround() || leaves.spent()) return false;
        var end = nurseryRay(root, cut, probes);
        if (end == null) return false;
        probes++;
        var point = Vec3.atCenterOf(end);
        var pos = nurseryObstacle(root, cut, Sight.ray(p, point, Sight.RANGE));
        if (pos == null || !Protection.permits(p, pos) || !Replant.looseSpruce(p.level().getBlockState(pos))
                || !leaves.clear(p, pos, point)) return false;
        // Look along this line again if a lower leaf hid it. Each retry spends a LeafShake attempt.
        if (!pos.equals(end)) probes--;
        return true;
    }

    /** Count only attempts made here. Chasing a visible drop on the other
     * side of a broad fork must not silently skip this side of the tree. */
    boolean tick(EntityPlayerMPFake p, Navigator navigator) {
        if (!branches.isEmpty() && p.onGround())
            branches.removeIf(point -> point.distanceToSqr(p.position()) <= .65 * .65);
        if (!branches.isEmpty()) {
            if (goal == null || !branches.contains(goal)) {
                goal = branches.stream().min(Comparator.comparingDouble(p.position()::distanceToSqr)).orElseThrow();
                approach = 0;
            }
            if (navigator.tick(p, goal, .3) != Navigator.Result.WALKING || ++approach >= 45) {
                branches.remove(goal);
                navigator.stop(p);
            }
            return true;
        }
        // Each side once. One look from there is enough, and a side without a way is passed over.
        if (side >= ring.size()) return false;
        if (navigator.tick(p, ring.get(side), .3) != Navigator.Result.WALKING || ++way >= 30) {
            navigator.stop(p);
            side++;
            way = 0;
        }
        return true;
    }
}
