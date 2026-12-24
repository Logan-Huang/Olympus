package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** The way out from one or several pursuers in view, for a worker that breaks off a fight or a creeper. */
final class EscapeLane {
    private EscapeLane() {}

    /** A blast this far from a building leaves it standing. */
    static final double WALLS = 12;

    /** The closest approach to any visible pursuer matters. Running
     * straight away from one can run straight into a second. */
    static double clearance(Vec3 heading, Vec3 away, List<Vec3> each) {
        double value = heading.dot(away);
        if (each.size() > 1)
            for (var direction : each) value = Math.min(value, heading.dot(direction));
        return value;
    }

    /** Prefer a clear outward lane. If a wall or drop is directly behind,
     * turn along it. Do not lead the mob through a known building or yard.
     * {@code toward}, when set, curves the lane up to 80 degrees toward a
     * teammate or home. It never points back at the pursuer.
     * Navigator independently checks the full stopping distance each tick.
     *
     * @param away from the nearest pursuer, and {@code each} away from every one close by */
    static Vec3 choose(EntityPlayerMPFake p, Claims claims, Vec3 away, List<Vec3> each, Vec3 toward) {
        var terrain = new NavigationTerrain(p);
        Vec3 best = away;
        double score = -100;
        // The pull toward a teammate or home never outweighs a blocked step, a yard or a building.
        double weight = toward == null ? 1 : 3;
        // What follows goes off where it catches up. Away from the walls is worth a slower lane.
        var walls = claims.precinct().nearest(p.level(), p.position(), WALLS);
        // A room is a dead end, and what follows goes off inside it. Whoever is out stays out.
        boolean outside = walls != null && !claims.building(p.blockPosition());
        double gap = walls == null ? 0 : Math.sqrt(walls.distanceToSqr(p.position()));
        for (int degrees : new int[]{0, 45, -45, 80, -80, 90, -90}) {
            if (Math.abs(degrees) == 90 && each.size() < 2) break;
            var heading = away.yRot((float) Math.toRadians(degrees));
            double value = clearance(heading, away, each) + (toward == null ? 0 : 2 * heading.dot(toward));
            for (double ahead : new double[]{.75, 1.5, 2.4, 3.4}) {
                var feet = BlockPos.containing(p.position().add(heading.scale(ahead)));
                var ground = terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ()));
                double step = ground.usable() ? Math.abs(ground.y() - p.getY()) : 9;
                if (step > 1.05 || !Protection.canWalk(p, feet) || outside && claims.building(feet)) {
                    value -= 3 * weight;
                    break;
                }
                // One block up or down is walkable on a hillside, only slower than level ground.
                if (step > .1) value -= .15 * weight;
                if (claims.inYard(feet) || claims.building(feet)) value -= weight;
            }
            if (outside) for (int ahead = 5; ahead <= 8; ahead++)
                if (claims.building(BlockPos.containing(p.position().add(heading.scale(ahead))))) {
                    value -= weight;
                    break;
                }
            if (walls != null) value += .22 * (Math.min(WALLS, Math.sqrt(walls.distanceToSqr(p.position().add(heading.scale(4))))) - gap);
            if (value > score) {
                score = value;
                best = heading;
            }
            if (toward == null && walls == null && value >= .999) break;
        }
        return p.position().add(best.scale(8));
    }
}
