package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** The next step of a direct run over ground that rises or falls by single blocks. Only surfaces the player can see. */
final class RoughGround {
    private static final double HALF = 0.32;

    private RoughGround() {}

    /** Is the next step and its braking room walkable, with a jump at most? */
    static boolean passable(EntityPlayerMPFake player, Vec3 heading) {
        return !Double.isNaN(rise(player, heading, 1.5));
    }

    /** Is a block to jump onto right ahead? */
    static boolean stepUp(EntityPlayerMPFake player, Vec3 heading) {
        return rise(player, heading, 0.75) > 0.6;
    }

    /** Highest step along a short sweep, or NaN when a cell is unseen, unsafe or more than a block off. */
    private static double rise(EntityPlayerMPFake player, Vec3 heading, double length) {
        if (heading.lengthSqr() < 0.99) return Double.NaN;
        var terrain = new NavigationTerrain(player).lavaMargin();
        var step = heading.scale(length);
        if (!player.level().getWorldBorder().isWithinBounds(player.getBoundingBox().expandTowards(step))) return Double.NaN;
        var here = terrain.at(new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ()));
        double top = 0;
        for (var cell : Sweep.cells(player.getX(), player.getZ(), step.x, step.z, HALF)) {
            var floor = terrain.at(cell);
            double rise = floor.y() - player.getY();
            if (!floor.usable() || Math.abs(rise) > 1.05 || rise > 0.6 && !here.jumpClear()
                    || !Protection.canWalk(player, BlockPos.containing(cell.x(), floor.y(), cell.z()))) return Double.NaN;
            top = Math.max(top, rise);
        }
        return top;
    }
}
