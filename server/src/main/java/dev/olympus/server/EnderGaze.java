package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Never meet an enderman's eyes. Vanilla angers an enderman when the player's view vector points at its
 * eyes within {@code 0.025 / distance} and it is in line of sight. This check uses a cone four times wider.
 */
final class EnderGaze {
    static final double RANGE = EndRules.STARE_RANGE;

    private EnderGaze() {}

    /** The vanilla test with a safety margin. {@code view} must be normalized. */
    static boolean staring(Vec3 view, Vec3 eye, Vec3 endermanEye) {
        var toward = endermanEye.subtract(eye);
        return EndRules.staring(view.x, view.y, view.z, toward.x, toward.y, toward.z);
    }

    /** Whether the current view would stare at any visible enderman. */
    static boolean risky(EntityPlayerMPFake player) {
        var eye = player.getEyePosition();
        var view = player.getViewVector(1).normalize();
        for (var enderman : player.level().getEntitiesOfClass(Enderman.class, new AABB(eye, eye).inflate(RANGE),
                e -> e.isAlive() && !e.isInvisibleTo(player))) {
            var other = new Vec3(enderman.getX(), enderman.getEyeY(), enderman.getZ());
            if (staring(view, eye, other) && player.hasLineOfSight(enderman)) return true;
        }
        return false;
    }

    /** An angry enderman opens its mouth. Players can see that. */
    static Enderman angry(EntityPlayerMPFake player, double range) {
        for (var enderman : player.level().getEntitiesOfClass(Enderman.class, player.getBoundingBox().inflate(range),
                e -> e.isAlive() && e.isCreepy() && player.hasLineOfSight(e))) return enderman;
        return null;
    }

    /** Drop the eyes to the ground in front, keeping the heading. Returns true if the view had to move. */
    static boolean avert(EntityPlayerMPFake player) {
        if (!risky(player)) return false;
        Survival.inputs(player).look(player.getYRot(), 80);
        player.setYHeadRot(player.getYRot());
        return true;
    }
}
