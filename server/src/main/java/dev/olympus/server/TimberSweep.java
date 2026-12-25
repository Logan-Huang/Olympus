package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** Walk the visible ground below the branches we actually cut. Merging and
 * falling out of view can hide a drop, but never authorize a new entity ID. */
final class TimberSweep {
    private final List<Vec3> branches = new ArrayList<>();
    private final List<Vec3> ring = new ArrayList<>();
    private final int deadline;
    private Vec3 goal;
    /** The side being looked at, and the ticks spent on the way to it. */
    private int approach, side, way;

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
