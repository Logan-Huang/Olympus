package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Short physical escapes when ordinary travel is unsafe. Never mine or place blocks. */
final class EmergencyExit {
    private BlockPos current;
    private BlockPos previous;
    private int previousTick;
    private Vec3 shore;

    void remember(EntityPlayerMPFake player, int now) {
        shore = null;
        if (player.onGround() && !player.blockPosition().equals(current)) {
            var here = new Cell(player.getBlockX(), player.getBlockZ());
            if (new NavigationTerrain(player).at(here).usable()) {
                previous = current;
                current = player.blockPosition();
                previousTick = now;
            }
        }
    }

    void trapped(EntityPlayerMPFake player, int now) {
        // With the eyes inside a block there is no reliable ray. Crouch, and only step back
        // if the player just walked off a witnessed, adjacent safe tile.
        var inputs = Survival.inputs(player).stopMovement();
        var refuge = player.blockPosition().equals(current) ? previous : current;
        if (refuge != null && now - previousTick <= 15 && refuge.getY() == player.getBlockY()
                && refuge.distManhattan(player.blockPosition()) == 1
                && !Protection.blocked(player.level(), refuge)) {
            var delta = Vec3.atBottomCenterOf(refuge).subtract(player.position());
            if (delta.horizontalDistance() > 0.2 && delta.horizontalDistance() <= 1.6) {
                Navigator.steer(player, delta, true);
            }
        }
        inputs.setSneaking(true);
    }

    void escape(EntityPlayerMPFake player, boolean liquid) {
        var inputs = Survival.inputs(player).stopMovement();
        // Hold jump in liquid. A single press cannot swim upward on successive ticks.
        if (liquid) inputs.start(ActionType.JUMP, Action.continuous());
        if (player.isUnderWater()) return;
        var terrain = new NavigationTerrain(player);
        if (shore != null) {
            if (shore.subtract(player.position()).horizontalDistance() < 0.3) {
                if (!liquid) return;
                shore = null;
            } else {
                var target = BlockPos.containing(shore);
                var surface = terrain.at(new Cell(target.getX(), target.getZ()));
                if (!surface.usable() || Math.abs(surface.y() - shore.y) > 0.01
                        || shore.distanceToSqr(player.position()) > 4) shore = null;
            }
        }
        if (shore == null) {
            for (var direction : Direction.Plane.HORIZONTAL) {
                var pos = player.blockPosition().relative(direction);
                var surface = terrain.at(new Cell(pos.getX(), pos.getZ()));
                if (!surface.usable() || surface.y() - player.getY() > (liquid ? 1 : 0.5)
                        || player.getY() - surface.y() > 1) continue;
                var candidate = new Vec3(pos.getX() + 0.5, surface.y(), pos.getZ() + 0.5);
                if (shore == null || candidate.distanceToSqr(player.position()) < shore.distanceToSqr(player.position())) {
                    shore = candidate;
                }
            }
        }
        if (shore != null) Navigator.steer(player, shore.subtract(player.position()), true);
    }
}
