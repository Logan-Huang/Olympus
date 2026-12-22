package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * The ground a fighting worker can step onto without looking away from its opponent. Samples only surfaces in view,
 * through the same terrain rules as walking: no drops of more than a block, no liquid, no protected ground. The full
 * survey runs every few ticks. The step itself is checked again on every tick it is taken.
 */
final class FightGround {
    private static final double STRIDE = 0.45, FAR = 3.6, HALF = 0.31;
    /** Room for the body to stop in, short of whatever ended the lane. */
    private static final double BRAKE = 0.4;
    private static final int FRESH = 5;
    private final double[] room = new double[Footwork.HEADINGS];
    private final double[] brink = new double[Footwork.HEADINGS];
    private boolean drops;
    private double ended;
    private Vec3 surveyed;
    private int at;
    private int heading = -1;

    /** The heading walked on the last tick, or -1. */
    int heading() { return heading; }

    /** Walkable distance in every direction. */
    double[] room(EntityPlayerMPFake p, int now) {
        if (surveyed != null && now - at < FRESH && surveyed.distanceToSqr(p.position()) < 0.36 || !p.onGround() && surveyed != null)
            return room;
        surveyed = p.position();
        at = now;
        var terrain = new NavigationTerrain(p).lavaMargin();
        for (int i = 0; i < room.length; i++) {
            room[i] = lane(p, terrain, Footwork.x(i), Footwork.z(i), FAR);
            brink[i] = room[i] < FAR - 0.1 && drops ? ended : Footwork.OPEN;
        }
        return room;
    }

    /** From the same survey, the distance to the edge of a drop in every direction. A wall or another body is no edge. */
    double[] brink() { return brink; }

    void stand(EntityPlayerMPFake p) {
        heading = -1;
        Survival.inputs(p).setSprinting(false).setForward(0).setStrafing(0);
    }

    /**
     * One tick of walking in a direction without turning, forwards, backwards or sideways as the view demands.
     * Climbs or drops one block on the way. False when that step is no longer there.
     */
    boolean walk(EntityPlayerMPFake p, int direction, boolean sprint) {
        double x = Footwork.x(direction), z = Footwork.z(direction);
        if (p.onGround()) {
            var terrain = new NavigationTerrain(p).lavaMargin();
            if (lane(p, terrain, x, z, 1.35) <= 0) {
                surveyed = null;
                stand(p);
                return false;
            }
            if (rises(p, terrain, x, z)) Survival.inputs(p).start(ActionType.JUMP, Action.once());
        }
        heading = direction;
        double yaw = Math.toRadians(p.getYRot());
        double forward = -Math.sin(yaw) * x + Math.cos(yaw) * z, left = Math.cos(yaw) * x + Math.sin(yaw) * z;
        Survival.inputs(p).setForward((float) forward).setStrafing((float) left).setSprinting(sprint && forward > 0.8);
        return true;
    }

    private static boolean rises(EntityPlayerMPFake p, NavigationTerrain terrain, double x, double z) {
        var next = BlockPos.containing(p.getX() + 0.8 * x, p.getY(), p.getZ() + 0.8 * z);
        var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
        return surface.usable() && surface.y() - p.getY() > 0.6;
    }

    /** How far the body can go this way before a wall, a hazard, a deeper drop or another body. */
    private double lane(EntityPlayerMPFake p, NavigationTerrain terrain, double x, double z, double far) {
        double height = p.getY();
        boolean jump = terrain.at(new NavigationRoute.Cell(p.getBlockX(), p.getBlockZ())).jumpClear();
        double clear = 0;
        drops = false;
        for (double ahead = STRIDE; ahead <= far + 1e-6; ahead += STRIDE) {
            double lowest = Double.MAX_VALUE, highest = -Double.MAX_VALUE;
            boolean lifts = true;
            for (int side = -1; side <= 1; side++) {
                int cellX = (int) Math.floor(p.getX() + ahead * x + side * HALF * z);
                int cellZ = (int) Math.floor(p.getZ() + ahead * z - side * HALF * x);
                if (cellX == p.getBlockX() && cellZ == p.getBlockZ()) continue;
                var surface = terrain.at(new NavigationRoute.Cell(cellX, cellZ));
                if (!surface.usable() || !Protection.canWalk(p, new BlockPos(cellX, p.getBlockY(), cellZ))) {
                    ended = clear;
                    drops = !surface.usable() && terrain.across(new NavigationRoute.Cell(cellX, cellZ), height) != LandRoute.Look.BARRIER;
                    return Math.max(0, clear - BRAKE);
                }
                lowest = Math.min(lowest, surface.y());
                highest = Math.max(highest, surface.y());
                lifts &= surface.jumpClear();
            }
            if (highest > -Double.MAX_VALUE) {
                double rise = highest - height;
                if (rise > 1.05 || rise > 0.6 && !jump || p.getY() - lowest > 1.05) {
                    ended = clear;
                    drops = p.getY() - lowest > 1.05;
                    return Math.max(0, clear - BRAKE);
                }
                height = highest;
                jump = lifts;
            }
            clear = ahead;
        }
        return clear;
    }
}
