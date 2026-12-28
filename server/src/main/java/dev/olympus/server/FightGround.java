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
    private static final double STRIDE = 0.45, FAR = 3.6, RUN = 5.4, HALF = 0.31;
    /** Room for the body to stop in, short of whatever ended the lane. */
    private static final double BRAKE = 0.4;
    /** Ground in view this long is enough to run on. */
    private static final double ROOM = 3.2;
    private static final int FRESH = 5;
    private final double[] room = new double[Footwork.HEADINGS];
    private final double[] brink = new double[Footwork.HEADINGS];
    private boolean drops;
    private double ended;
    private double surveyedTo;
    private Vec3 surveyed;
    private int at;
    private int heading = -1;

    private java.util.function.Predicate<BlockPos> closed = at -> false;

    /** Ground that no lane leads onto, such as the rooms of a house in front of a creeper. Null for none. */
    void keepOut(java.util.function.Predicate<BlockPos> of) { closed = of == null ? at -> false : of; }

    /** The heading walked on the last tick, or -1. */
    int heading() { return heading; }

    /** Walkable distance in every direction. */
    double[] room(EntityPlayerMPFake p, int now) { return room(p, now, FAR); }

    private double[] room(EntityPlayerMPFake p, int now, double far) {
        if (surveyed != null && surveyedTo >= far && now - at < FRESH && surveyed.distanceToSqr(p.position()) < 0.36 || !p.onGround() && surveyed != null)
            return room;
        surveyed = p.position();
        surveyedTo = far;
        at = now;
        var terrain = new NavigationTerrain(p).lavaMargin();
        for (int i = 0; i < room.length; i++) {
            room[i] = lane(p, terrain, Footwork.x(i), Footwork.z(i), far);
            brink[i] = room[i] < far - 0.1 && drops ? ended : Footwork.OPEN;
        }
        return room;
    }

    /** Is there ground to run on, on the far side from something? A dead end only uses up the room that is left. */
    boolean open(EntityPlayerMPFake p, int now, Vec3 from) {
        var away = p.position().subtract(from).horizontal().normalize();
        var room = room(p, now);
        for (int i = 0; i < room.length; i++) if (room[i] >= ROOM && Footwork.x(i) * away.x + Footwork.z(i) * away.z > .3) return true;
        return false;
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

    /** A block to climb under any part of the body's next stride. */
    private static boolean rises(EntityPlayerMPFake p, NavigationTerrain terrain, double x, double z) {
        for (int side = -1; side <= 1; side++) {
            var next = BlockPos.containing(p.getX() + 0.8 * x + side * HALF * z, p.getY(), p.getZ() + 0.8 * z - side * HALF * x);
            var surface = terrain.at(new NavigationRoute.Cell(next.getX(), next.getZ()));
            if (surface.usable() && surface.y() - p.getY() > 0.6) return true;
        }
        return false;
    }

    /**
     * A run along a route can come to a halt on broken ground, hopping at a bank or turning between two blocked steps
     * while the pursuer walks up. True for a second and a half after that, for {@link #run} to pick its way out.
     */
    boolean halted(EntityPlayerMPFake p, int now) {
        if (now < detour) return true;
        if (mark == null || now - markedAt > HALT + 1) {
            mark = p.position();
            markedAt = now;
        } else if (now - markedAt >= HALT) {
            boolean still = mark.subtract(p.position()).horizontalDistance() < 0.45;
            mark = p.position();
            markedAt = now;
            if (still) detour = now + 30;
            return still;
        }
        return false;
    }

    private static final int HALT = 6;
    private int detour, markedAt;
    private Vec3 mark;

    /** One tick of running from all of them over whatever ground is in view. False with nowhere to go. */
    boolean run(EntityPlayerMPFake p, int now, java.util.List<Footwork.Foe> foes, double pullX, double pullZ) {
        var step = Footwork.away(foes, room(p, now, RUN), brink, pullX, pullZ, heading);
        if (step.stand()) {
            stand(p);
            return false;
        }
        Navigator.face(p, p.getEyePosition().add(4 * Footwork.x(step.heading()), 0, 4 * Footwork.z(step.heading())), 60f);
        return walk(p, step.heading(), p.getFoodData().getFoodLevel() > 6);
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
                if (closed.test(new BlockPos(cellX, p.getBlockY(), cellZ))) {
                    ended = clear;
                    return Math.max(0, clear - BRAKE);
                }
                var surface = terrain.at(new NavigationRoute.Cell(cellX, cellZ));
                if (!surface.usable() || !Protection.canWalk(p, new BlockPos(cellX, p.getBlockY(), cellZ))) {
                    ended = clear;
                    drops = !surface.usable() && terrain.across(new NavigationRoute.Cell(cellX, cellZ), height).kind() != LandRoute.Kind.BARRIER;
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
