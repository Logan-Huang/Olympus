package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Pick a new visible vantage point in small batches, then reach it on foot before looking again. */
final class Scout {
    private final List<Vec3> visited = new ArrayList<>();
    private final double radius;
    private int probes;
    private int walks;
    private int ticks;
    private Vec3 choice;
    private double best;
    private Vec3 direction;
    private Navigator navigator;

    Scout(double radius) { this.radius = radius; }

    Skill.Outcome tick(EntityPlayerMPFake player, Survey survey) {
        if (navigator != null) {
            var result = navigator.tick(player, choice, 0.85);
            if (result == Navigator.Result.WALKING && ++ticks < 95) return Skill.Outcome.RUNNING;
            navigator.stop(player);
            navigator = null;
            if (result == Navigator.Result.UNSAFE && (player.isOnFire() || player.isInLiquid())) return Skill.Outcome.FAILED;
            visited.add(choice);
            if (result == Navigator.Result.ARRIVED || player.position().distanceToSqr(visited.getFirst()) > 9) {
                return Skill.Outcome.SUCCESS;
            }
        }
        if (walks >= (radius > 20 ? 28 : 8)) return Skill.Outcome.FAILED;
        if (!player.onGround()) return Skill.Outcome.RUNNING;
        if (probes == 0) {
            if (visited.isEmpty()) visited.add(player.position());
            var leaves = survey.nearestFoliage(player);
            var heading = Vec3.directionFromRotation(0, Math.floorMod(player.getUUID().hashCode(), 360));
            direction = leaves == null ? heading : Vec3.atCenterOf(leaves).subtract(player.position()).horizontal().normalize();
            best = Double.NEGATIVE_INFINITY;
            choice = null;
        }
        var terrain = new NavigationTerrain(player);
        for (int i = 0; i < 3; i++, probes++) {
            int distance = switch (probes / 12) { case 0 -> 7; case 1 -> 5; default -> 3; };
            var offset = Vec3.directionFromRotation(0, probes * 30).scale(distance);
            var cell = new NavigationRoute.Cell(player.getBlockX() + (int) Math.round(offset.x),
                    player.getBlockZ() + (int) Math.round(offset.z));
            var surface = terrain.at(cell);
            if (!surface.usable()) continue;
            var point = new Vec3(cell.x() + 0.5, surface.y(), cell.z() + 0.5);
            if (point.distanceToSqr(visited.getFirst()) > radius * radius) continue;
            double clearance = visited.stream().mapToDouble(point::distanceTo).min().orElse(0);
            if (clearance < 2.5) continue;
            double score = direction.dot(offset) + Math.min(clearance, 7) + (surface.y() - player.getY()) * 0.65;
            if (score > best) {
                best = score;
                choice = point;
            }
        }
        if (probes == 36) {
            if (choice == null) return Skill.Outcome.FAILED;
            navigator = new Navigator();
            walks++;
            ticks = 0;
            probes = 0;
        }
        return Skill.Outcome.RUNNING;
    }

    void stop(EntityPlayerMPFake player) {
        if (navigator != null) navigator.stop(player);
    }
}
