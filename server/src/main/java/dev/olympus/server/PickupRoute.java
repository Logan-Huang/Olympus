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

    /** Drops slide into corners or under a surviving log. Aim for the nearest
     * visible stance whose pickup volume includes this exact item. */
    Navigator.Result approach(EntityPlayerMPFake p, Navigator navigator, ItemEntity drop, int age) {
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
