package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Reach a real item from an adjacent visible pickup stance. */
final class PickupRoute {
    private Vec3 landing;
    private UUID pursuing;
    private BlockPos resting;
    private final Set<BlockPos> rejected = new HashSet<>();
    private double closest;
    private int improveBy;
    private int reconsider;
    private final LeafShake shake;
    private int settle;

    PickupRoute() { shake = null; }

    /** Timber and loose supplies may also be knocked off a natural crown. */
    PickupRoute(Claims claims) { shake = new LeafShake(claims); }

    /** Resting on a natural leaf above a single step: walking cannot reach it. */
    static boolean inCanopy(EntityPlayerMPFake p, ItemEntity drop) {
        return drop.onGround() && drop.getY() > p.getY() + 1.2 && LeafShake.natural(p.level().getBlockState(
                BlockPos.containing(drop.getX(), drop.getY() - 0.05, drop.getZ())));
    }

    void stop(EntityPlayerMPFake p) {
        if (shake != null) shake.stop(p);
    }

    boolean opening() { return shake != null && shake.active(); }

    /** Continue a leaf cut started here. False once it ends. */
    boolean continueOpening(EntityPlayerMPFake p) {
        if (!opening()) return false;
        if (shake.tick(p) != Skill.Outcome.RUNNING) {
            settle = p.level().getServer().getTickCount() + 12;
            reconsider = 0;
            return false;
        }
        return true;
    }

    /** A low oak hangs its crown at head height all round the trunk, so a stack in the
     * cut column has no free stance beside it. Open the head-height leaf of the side
     * cell nearest to us, as a person would push into the bush. One witnessed leaf
     * at a time, in reach, natural only. */
    boolean openPocket(EntityPlayerMPFake p, BlockPos center) {
        if (shake == null || shake.active() || shake.spent() || !p.onGround()
                || Math.abs(center.getY() - p.getBlockY()) > 1) return false;
        var sides = new java.util.ArrayList<BlockPos>();
        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) sides.add(center.relative(side));
        sides.sort(java.util.Comparator.comparingDouble(cell -> cell.distToCenterSqr(p.position())));
        for (var cell : sides) {
            for (var leaf : new BlockPos[] {cell.above(), cell}) {
                if (leaf.getY() < p.getBlockY() || !Sight.sees(p, leaf) && !Sight.hits(Sight.ray(p,
                        Vec3.atBottomCenterOf(leaf).add(0, 0.01, 0), Sight.RANGE), leaf)) continue;
                if (shake.clear(p, leaf)) return true;
            }
        }
        // From farther out, the outer ring of the crown is in the way first.
        var leaf = LeafShake.inTheWay(p, center, 2);
        return leaf != null && shake.clear(p, leaf);
    }

    /** Drops slide into corners or under a surviving log. Aim for the nearest
     * visible stance whose pickup volume includes this exact item. */
    Navigator.Result approach(EntityPlayerMPFake p, Navigator navigator, ItemEntity drop, int age) {
        if (shake != null) {
            int tick = p.level().getServer().getTickCount();
            if (opening()) {
                navigator.stop(p);
                continueOpening(p);
                return Navigator.Result.WALKING;
            }
            // Let the stack fall and land before choosing a stance for it.
            if (tick < settle && !drop.onGround()) return Navigator.Result.WALKING;
            if (inCanopy(p, drop)) {
                if (shake.begin(p, drop)) {
                    navigator.stop(p);
                    return Navigator.Result.WALKING;
                }
                // Stand under it at our own level, where its leaf is in reach. Without a
                // visible face from there, fall back to the ordinary stance search.
                var below = new Vec3(drop.getX(), p.getY(), drop.getZ());
                if (!shake.spent() && below.subtract(p.position()).horizontalDistance() > 1.2) {
                    var walk = navigator.tick(p, below, 1.1);
                    if (walk == Navigator.Result.WALKING) return walk;
                }
            }
        }
        if (age > 18 && drop.onGround() && p.onGround() && p.distanceToSqr(drop) <= 8 * 8) {
            int tick = p.level().getServer().getTickCount();
            if (!drop.getUUID().equals(pursuing) || !drop.blockPosition().equals(resting)) {
                pursuing = drop.getUUID();
                resting = drop.blockPosition().immutable();
                rejected.clear();
                landing = null;
                reconsider = 0;
            }
            if (tick >= reconsider && (landing == null || !touches(p, landing, drop))) {
                reconsider = tick + 16;
                landing = null;
                closest = Double.POSITIVE_INFINITY;
                double best = Double.POSITIVE_INFINITY;
                var terrain = new NavigationTerrain(p, true);
                var center = drop.blockPosition();
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    var cell = new NavigationRoute.Cell(center.getX() + dx, center.getZ() + dz);
                    var floor = terrain.at(cell);
                    if (!floor.usable()) continue;
                    var point = new Vec3(cell.x() + .5, floor.y(), cell.z() + .5);
                    if (rejected.contains(BlockPos.containing(point)) || !touches(p, point, drop)) continue;
                    double distance = p.position().distanceToSqr(point);
                    if (distance < best) { landing = point; best = distance; }
                }
            }
            if (landing != null && touches(p, landing, drop)) {
                double remaining = p.position().distanceTo(landing);
                if (remaining + 0.15 < closest) {
                    closest = remaining;
                    improveBy = tick + 24;
                }
                var result = navigator.tick(p, landing, .18);
                if (result == Navigator.Result.WALKING && tick < improveBy
                        || result == Navigator.Result.ARRIVED && p.getBoundingBox().inflate(1, .5, 1)
                        .intersects(drop.getBoundingBox())) return result;
                // The nearest clear tile may be on the wrong side of a bank.
                // Try each visible pickup stance once for this specific resting stack.
                rejected.add(BlockPos.containing(landing));
                landing = null;
                reconsider = tick + 1;
                navigator.stop(p);
                return Navigator.Result.WALKING;
            }
        }
        // No stance touches it: it lies in a pocket of the crown. Open a way in.
        if (landing == null && drop.onGround() && p.onGround() && p.distanceToSqr(drop) <= 6 * 6
                && openPocket(p, drop.blockPosition())) {
            navigator.stop(p);
            return Navigator.Result.WALKING;
        }
        // Never chase the vertical coordinate of a log falling through the crown.
        Vec3 goal = drop.position();
        if (goal.y > p.getY() + 1.25 && !drop.onGround())
            goal = goal.with(net.minecraft.core.Direction.Axis.Y, p.getY());
        return navigator.tick(p, goal, age <= 20 ? 0.95 : 0.56);
    }

    private boolean touches(EntityPlayerMPFake p, Vec3 point, ItemEntity drop) {
        return p.getBoundingBox().move(point.subtract(p.position())).inflate(.8, .5, .8)
                .intersects(drop.getBoundingBox());
    }
}
