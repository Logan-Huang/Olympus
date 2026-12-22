package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** A fitting fixes the click, not the builder's feet. Only an observed, open
 * patch next to the suggested stance can replace it. Never clear a workstation. */
final class PorchApproach {
    private final Set<BlockPos> tried = new HashSet<>();
    private BlockPos last;
    private Walk step;

    boolean retry(Walk failed) {
        return failed == step && failed.obstructed();
    }

    Walk walk(EntityPlayerMPFake player, Claims claims, BlockPos target, BlockPos preferred) {
        if (!target.equals(last)) {
            last = target;
            tried.clear();
        }
        if (tried.size() >= 4) return null;
        if (tried.add(preferred) && !near(player, preferred) && !Place.occupied(player, preferred)
                && PorchGardener.permitted(player, claims, preferred) && !Sight.sees(player, preferred))
            return step = new Walk(preferred, .34).surfaceTrip(player.blockPosition());

        var view = new NavigationTerrain(player, true).surfaceTrip();
        BlockPos best = null;
        double score = Double.MAX_VALUE;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            // A flower and a bench can close both sides of the planned
            // stance. Try the far side of the work itself as well.
            var at = target.atY(preferred.getY()).offset(x, 0, z);
            if (at.equals(target) || tried.contains(at) || near(player, at) || Sight.sees(player, at)
                    || !PorchGardener.permitted(player, claims, at) || Place.occupied(player, at)) continue;
            var surface = view.at(new NavigationRoute.Cell(at.getX(), at.getZ()));
            if (!surface.level(at.getY()) && !surface.level(at.getY() - 1.0 / 16)) continue;
            double cost = at.distSqr(target) + .25 * at.distSqr(player.blockPosition());
            if (cost < score) {
                score = cost;
                best = at;
            }
        }
        if (best == null) return null;
        tried.add(best);
        return step = new Walk(best, .34).surfaceTrip(player.blockPosition());
    }

    private static boolean near(EntityPlayerMPFake p, BlockPos at) {
        return p.position().distanceToSqr(Vec3.atBottomCenterOf(at)) < .42 * .42;
    }
}
