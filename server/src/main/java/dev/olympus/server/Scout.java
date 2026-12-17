package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Pick a new visible vantage point in small batches, then reach it on foot before looking again. */
final class Scout {
    private final List<Vec3> visited = new ArrayList<>();
    private final double radius;
    private final CanopyStep clearing;
    private int probes;
    private int walks;
    private int ticks;
    private Vec3 choice;
    private double best;
    private Vec3 direction;
    private Vec3 walkStart;
    private boolean canopy;
    private Navigator navigator;

    Scout(double radius) { this(radius, null); }

    Scout(double radius, Claims claims) {
        this.radius = radius;
        clearing = claims == null ? null : new CanopyStep(claims);
    }

    Skill.Outcome tick(EntityPlayerMPFake player, Survey survey) {
        if (clearing != null && clearing.active()) {
            var status = clearing.tick(player);
            if (status == Skill.Outcome.RUNNING) return status;
            clearing.stop(player);
            // Survey the opening anew. Never assume that it contains a foothold or a trunk.
            return status == Skill.Outcome.SUCCESS ? status : Skill.Outcome.RUNNING;
        }
        if (navigator != null) {
            var result = navigator.tick(player, choice, 0.85);
            if (result == Navigator.Result.WALKING && ++ticks < 95) return Skill.Outcome.RUNNING;
            navigator.stop(player);
            navigator = null;
            if (result == Navigator.Result.UNSAFE && (player.isOnFire() || player.isInLiquid())) return Skill.Outcome.FAILED;
            visited.add(choice);
            if (result == Navigator.Result.ARRIVED || player.position().distanceToSqr(walkStart) > 9) {
                return Skill.Outcome.SUCCESS;
            }
        }
        if (walks >= (radius > 20 ? 28 : 8)) return Skill.Outcome.FAILED;
        if (!player.onGround()) return Skill.Outcome.RUNNING;
        var terrain = new NavigationTerrain(player, true);
        if (probes == 0) {
            if (visited.isEmpty()) visited.add(player.position());
            canopy = terrain.leaves(new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ()));
            var leaves = canopy ? null : survey.nearestFoliage(player);
            var heading = Vec3.directionFromRotation(0, Math.floorMod(player.getUUID().hashCode(), 360));
            direction = leaves == null ? heading : Vec3.atCenterOf(leaves).subtract(player.position()).horizontal().normalize();
            best = Double.NEGATIVE_INFINITY;
            choice = null;
        }
        int end = canopy ? 40 : 36;
        for (int i = 0; i < 3 && probes < end; i++, probes++) {
            int distance = switch (probes / 12) { case 0 -> 7; case 1 -> 5; case 2 -> 3; default -> 1; };
            var offset = Vec3.directionFromRotation(0, probes * (distance == 1 ? 90 : 30)).scale(distance);
            var cell = new NavigationRoute.Cell(player.getBlockX() + (int) Math.round(offset.x),
                    player.getBlockZ() + (int) Math.round(offset.z));
            var surface = terrain.at(cell);
            if (!surface.usable()) continue;
            var point = new Vec3(cell.x() + 0.5, surface.y(), cell.z() + 0.5);
            if (point.distanceToSqr(visited.getFirst()) > radius * radius) continue;
            double clearance = visited.stream().mapToDouble(point::distanceTo).min().orElse(0);
            double drop = player.getY() - surface.y();
            if (drop > 1 && !surface.dropClear()) continue;
            if (clearance < (canopy ? 1.05 : 2.5)) continue;
            double score = direction.dot(offset) + Math.min(clearance, 7) - drop * 0.65;
            // A spawn on a crown can hide every trunk. Prefer observable steps toward the ground.
            if (canopy) {
                score += drop * 12;
                if (!terrain.leaves(cell)) score += 10;
                if (distance == 1 && drop > 0) score += 8;
            }
            if (score > best) {
                best = score;
                choice = point;
            }
        }
        if (probes == end) {
            if (canopy && clearing != null && (choice == null || choice.y >= player.getY())
                    && clearing.begin(player, terrain)) {
                probes = 0;
                return Skill.Outcome.RUNNING;
            }
            if (choice == null) return Skill.Outcome.FAILED;
            navigator = new Navigator();
            walkStart = player.position();
            walks++;
            ticks = 0;
            probes = 0;
        }
        return Skill.Outcome.RUNNING;
    }

    void stop(EntityPlayerMPFake player) {
        if (navigator != null) navigator.stop(player);
        if (clearing != null) clearing.stop(player);
    }
}
