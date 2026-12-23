package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;

/** One short, bounded look independent of the current opponent or weapon. A shot never grants a target. */
record IncomingShot(Vec3 source, boolean splash, CombatPlan.Approach path, Projectile body) {
    private static final EntityTypeTest<Entity, Projectile> SHOTS = EntityTypeTest.forClass(Projectile.class);
    private static final int LIMIT = 6;

    /** A ghast's fireball or a breeze's wind charge can be hit back the way it came. */
    boolean returnable() {
        return body.typeHolder().is(EntityTypeTags.REDIRECTABLE_PROJECTILE);
    }

    static IncomingShot observe(EntityPlayerMPFake player) {
        var flying = new ArrayList<Projectile>(LIMIT);
        player.level().getEntities(SHOTS, player.getBoundingBox().inflate(16, 12, 16),
                shot -> (shot instanceof AbstractArrow || shot instanceof AbstractHurtingProjectile
                        || shot instanceof ThrownSplashPotion)
                        && shot.isAlive() && !shot.isInvisibleTo(player) && !(shot.getOwner() instanceof Player)
                        && shot.getDeltaMovement().lengthSqr() > .25 * .25, flying, LIMIT);
        IncomingShot first = null;
        var body = player.getBoundingBox().getCenter();
        for (var shot : flying) {
            if (!NavigationTerrain.loaded(player.level(), player.blockPosition(), shot.blockPosition())
                    || !player.hasLineOfSight(shot)) continue;
            var v = shot.getDeltaMovement();
            boolean splash = shot instanceof ThrownSplashPotion;
            double drag = shot instanceof AbstractArrow || splash ? .99 : 1;
            var path = CombatPlan.closest(shot.getX(), shot.getY(), shot.getZ(), v.x, v.y, v.z, shot.getGravity(),
                    drag, body.x, body.y, body.z, 16);
            if (CombatPlan.incoming(path, v.length()) && CombatPlan.earlier(path, first == null ? null : first.path()))
                first = new IncomingShot(shot.position(), splash, path, shot);
        }
        return first;
    }
}
