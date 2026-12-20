package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** Aim only at the first solid contact. A nearer player, mob or block vetoes the input. */
final class EntityReach {
    private EntityReach() {}

    static Vec3 aim(EntityPlayerMPFake player, Entity target) {
        if (target.level() != player.level() || !target.isAlive() || !target.isPickable()
                || target.isInvisibleTo(player) || !player.isWithinEntityInteractionRange(target, 0)
                || !NavigationTerrain.loaded(player.level(), player.blockPosition(), target.blockPosition())
                || !Protection.permits(player, target.blockPosition()) || !player.hasLineOfSight(target)) return null;
        Survival.inputs(player).lookAt(target.getBoundingBox().getCenter());
        player.setYHeadRot(player.getYRot());
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1).scale(Math.min(3, player.entityInteractionRange())));
        var contact = target.getBoundingBox().clip(eye, end).orElse(null);
        if (contact == null) return null;
        var ray = Sight.ray(player, contact);
        if (ray == null || ray.getType() != HitResult.Type.MISS) return null;
        var obstacles = new ArrayList<Entity>();
        player.level().getEntities(EntityTypeTest.forClass(Entity.class), new AABB(eye, contact).inflate(0.5),
                other -> {
                    if (other == player || other == target || !other.isPickable()) return false;
                    var box = other.getBoundingBox().inflate(other.getPickRadius());
                    return box.contains(eye) || box.clip(eye, contact).isPresent();
                }, obstacles, 1);
        return obstacles.isEmpty() ? contact : null;
    }
}
