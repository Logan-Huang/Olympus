package dev.olympus.server;

import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Where to step between two blows when several opponents, or one that hits hard, are close. Pure arithmetic over
 * positions in view, so it has unit tests. A worker walks backwards almost twice as fast as a zombie walks forward.
 * It is only hurt when it stands still, steps into a second mob or runs out of room.
 */
final class Footwork {
    private Footwork() {}

    static final int HEADINGS = 16;
    /** Blocks per tick on foot, facing the fight, and in a sprint with the back turned. */
    static final double WALK = 0.212, RUN = 0.275;
    /** Room kept beyond a mob's longest blow. */
    static final double MARGIN = 0.35;
    /** How far a blow can throw a worker. */
    private static final double THROW = 2;
    /** In a survey, no edge in that direction. */
    static final double OPEN = 9;
    /** Ticks to turn the back before a sprint gains anything. */
    private static final int TURN = 3;

    /**
     * An opponent, relative to the worker. {@code reach} is centre to centre, {@code speed} what its kind can do in
     * blocks per tick and {@code blow} the health one of its hits costs this worker.
     */
    record Foe(double x, double z, double reach, double speed, double blow) {
        double gap() { return Math.hypot(x, z) - reach; }
    }

    /** One of the {@link #HEADINGS} directions, or -1 to stand. {@code hurt} is the expected cost, 0 for a clean step. */
    record Step(int heading, boolean run, double hurt, double clearance) {
        boolean stand() { return heading < 0; }
    }

    static double x(int heading) { return Math.sin(2 * Math.PI * heading / HEADINGS); }

    static double z(int heading) { return Math.cos(2 * Math.PI * heading / HEADINGS); }

    /**
     * The step that keeps every opponent out of reach for {@code ticks}. {@code room} is the walkable distance in each
     * direction and {@code brink} the distance to a drop. The pull points toward open ground, a teammate or where the fight began, and only decides between
     * steps that are about equally safe. {@code last} is the heading in use, kept unless another is clearly better.
     */
    static Step choose(List<Foe> foes, double[] room, double[] brink, int ticks, double pullX, double pullZ, int last, boolean mayRun) {
        return best(foes, room, brink, ticks, pullX, pullZ, last, 0, mayRun ? 1 : 0, 2.2, null, foes);
    }

    /**
     * The same while an arrow is due. {@code toll} is the health it is expected to cost for each heading, and for
     * standing still in the last place. {@code pushers} are all who could throw the worker off an edge, archers too.
     */
    static Step choose(List<Foe> foes, double[] room, double[] brink, int ticks, double pullX, double pullZ, int last,
                       double[] toll, List<Foe> pushers) {
        return best(foes, room, brink, ticks, pullX, pullZ, last, 0, 1, 2.2, toll, pushers);
    }

    /** What the arrows due are expected to cost on each heading, and standing still in the last place. */
    static double[] toll(List<ArcherRules.Line> due, double blow) {
        var toll = new double[HEADINGS + 1];
        for (int i = 0; i <= HEADINGS; i++) for (var line : due)
            toll[i] += blow * (i == HEADINGS ? 1 : 1 - line.cleared(new ArcherRules.Heading(x(i), z(i))));
        return toll;
    }

    /** The way to run when the fight is over for this worker: as far from all of them as the ground in view allows. */
    static Step away(List<Foe> foes, double[] room, double[] brink, double pullX, double pullZ, int last) {
        return best(foes, room, brink, 18, pullX, pullZ, last, 1, 1, 9, null, foes);
    }

    private static Step best(List<Foe> foes, double[] room, double[] brink, int ticks, double pullX, double pullZ, int last,
                             int slowest, int fastest, double enough, double[] toll, List<Foe> pushers) {
        Step best = null;
        double bestScore = -Double.MAX_VALUE;
        for (int heading = -1; heading < HEADINGS; heading++) {
            if (heading >= 0 && room[heading] < 0.4) continue;
            for (int gait = heading < 0 ? 0 : slowest; gait <= (heading < 0 ? 0 : fastest); gait++) {
                var step = follow(foes, heading < 0 ? 0 : room[heading], heading, gait == 1, ticks);
                double score = -step.hurt() + 0.9 * Math.min(step.clearance(), enough) - (gait == 1 ? 0.5 : 0)
                        - 1.4 * exposed(pushers, brink, heading, heading < 0 ? 0 : Math.min(room[heading], travelled(ticks, gait == 1)));
                if (heading >= 0) score += x(heading) * pullX + z(heading) * pullZ + 0.08 * Math.min(room[heading], 4);
                if (toll != null) score -= toll[heading < 0 ? HEADINGS : heading] * (gait == 1 ? 1 : 1.25);
                if (heading == last) score += 0.25;
                if (score > bestScore) {
                    bestScore = score;
                    best = step;
                }
            }
        }
        return best;
    }

    /**
     * From 0 to 1, how close behind the worker the ground ends at the end of a step, seen from whoever could hit it.
     * A blow throws a body more than a block, and the fall costs more than the blow.
     */
    private static double exposed(List<Foe> foes, double[] brink, int heading, double gone) {
        double hx = heading < 0 ? 0 : gone * x(heading), hz = heading < 0 ? 0 : gone * z(heading), nearest = THROW;
        for (int way = 0; way < HEADINGS; way++) {
            if (brink[way] >= OPEN) continue;
            double ex = brink[way] * x(way) - hx, ez = brink[way] * z(way) - hz, edge = Math.hypot(ex, ez);
            if (edge >= nearest) continue;
            for (var foe : foes) {
                double ax = hx - foe.x(), az = hz - foe.z(), from = Math.hypot(ax, az);
                if (foe.gap() > 3 || edge > 0.1 && ex * ax + ez * az < 0.7 * edge * from) continue;
                nearest = edge;
                break;
            }
        }
        return 1 - nearest / THROW;
    }

    /** Every opponent walks straight at the worker while it takes one heading. */
    private static Step follow(List<Foe> foes, double room, int heading, boolean run, int ticks) {
        double hurt = 0, clearance = Double.MAX_VALUE;
        double hx = heading < 0 ? 0 : x(heading), hz = heading < 0 ? 0 : z(heading);
        for (var foe : foes) {
            double fx = foe.x(), fz = foe.z(), gap = foe.gap();
            for (int tick = 1; tick <= ticks; tick++) {
                double gone = heading < 0 ? 0 : Math.min(room, travelled(tick, run));
                double dx = hx * gone - fx, dz = hz * gone - fz, distance = Math.hypot(dx, dz);
                double pace = Math.min(foe.speed(), Math.max(0, distance - 0.8));
                if (distance > 1e-6) {
                    fx += dx / distance * pace;
                    fz += dz / distance * pace;
                }
                gap = distance - pace - foe.reach();
                if (gap < MARGIN) hurt += foe.blow() * Math.min(1, (MARGIN - gap) / 0.5) / 8;
            }
            clearance = Math.min(clearance, gap);
        }
        return new Step(heading, run, hurt, foes.isEmpty() ? 0 : clearance);
    }

    /** Distance covered from a standstill. Ground friction takes about five ticks to give full speed. */
    static double travelled(int ticks, boolean run) {
        int moving = run ? Math.max(0, ticks - TURN) : ticks;
        return (run ? RUN : WALK) * (moving - 1.2 * (1 - Math.pow(0.546, moving)));
    }

    /**
     * How good a place is to jump down to from a pillar: far from the nearest of them, rather off a wall than against it, and
     * never within four blocks of one unless it is nearer still up here.
     */
    static double landing(Vec3 from, Vec3 feet, List<Vec3> foes, Vec3 outward) {
        double near = 32, now = 32;
        for (var foe : foes) {
            near = Math.min(near, foe.subtract(feet).horizontalDistance());
            now = Math.min(now, foe.subtract(from).horizontalDistance());
        }
        if (near < 4 && near <= now) return -Double.MAX_VALUE;
        return near + 1.5 * feet.subtract(from).horizontal().normalize().dot(outward);
    }
}
