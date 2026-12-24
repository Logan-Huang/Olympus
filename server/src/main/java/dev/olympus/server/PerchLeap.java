package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Down from a pillar or a low scaffold in front of a creeper. A walk away from danger takes no step deeper than one block, so
 * a builder two blocks up used to stay there, just inside the reach of the fuse. A fall of two or three blocks does no harm.
 * Only onto a full block in view with a clear column over it, on the side away from what comes.
 */
final class PerchLeap {
    /** Blocks to the edge, and ticks for the whole of it. */
    private static final int EDGE = 3, PATIENCE = 30;
    private Vec3 landing;
    private int ticks;

    /** Finds the place to land on. False when there is none, or nothing to jump off from. */
    boolean ready(EntityPlayerMPFake p, List<Vec3> foes, Vec3 outward) {
        if (landing != null) return true;
        if (!p.onGround() || p.isInLiquid()) return false;
        landing = choose(p, foes, outward);
        ticks = 0;
        if (landing != null) Olympus.LOG.info("event=creeper_leap player={} from={} to={}", p.getScoreboardName(),
                p.blockPosition().toShortString(), BlockPos.containing(landing).toShortString());
        return landing != null;
    }

    /** One tick of it. False once the feet are down, or when the place is no longer free. */
    boolean tick(EntityPlayerMPFake p) {
        if (landing == null) return false;
        boolean down = p.onGround() && p.getY() <= landing.y + .1;
        if (down || ++ticks > PATIENCE || p.isInLiquid() || p.onGround() && !still(p)) {
            landing = null;
            Survival.inputs(p).stopMovement();
            return false;
        }
        var way = landing.subtract(p.position()).horizontal();
        if (way.length() > .15) Navigator.steer(p, way, true);
        else Survival.inputs(p).stopMovement();
        return true;
    }

    /** The place is looked at again until the body is over the edge. */
    private boolean still(EntityPlayerMPFake p) {
        var cell = BlockPos.containing(landing);
        if (p.getBlockX() == cell.getX() && p.getBlockZ() == cell.getZ()) return true;
        return new NavigationTerrain(p, true).at(new NavigationRoute.Cell(cell.getX(), cell.getZ())).dropClear();
    }

    private static Vec3 choose(EntityPlayerMPFake p, List<Vec3> foes, Vec3 outward) {
        var terrain = new NavigationTerrain(p, true);
        Vec3 best = null;
        double most = -Double.MAX_VALUE;
        for (var side : Direction.Plane.HORIZONTAL) for (int step = 1; step <= EDGE; step++) {
            var cell = p.blockPosition().relative(side, step);
            var surface = terrain.at(new NavigationRoute.Cell(cell.getX(), cell.getZ()));
            if (!surface.usable() || !Protection.canWalk(p, cell)) break;
            if (surface.level(p.getY())) continue;
            if (surface.dropClear()) {
                var feet = new Vec3(cell.getX() + .5, surface.y(), cell.getZ() + .5);
                double score = Footwork.landing(p.position(), feet, foes, outward);
                if (score > most) {
                    most = score;
                    best = feet;
                }
            }
            break;
        }
        return best;
    }
}
