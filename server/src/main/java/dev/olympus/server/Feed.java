package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.UUID;

/** Offer one wheat to a single observed adult at the authorized position. */
final class Feed implements Skill {
    private final Claims claims;
    private final BlockPos target;
    private final Navigator navigator = new Navigator();
    private UUID animal;
    private int ticks;
    private String detail = "approaching livestock";

    Feed(Claims claims, BlockPos target) {
        this.claims = claims;
        this.target = target.immutable();
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (++ticks > 240 || !Farm.ready(player)) return fail("unsafe, busy or timed out");
        if (player.position().distanceToSqr(Vec3.atCenterOf(target)) > Sight.RANGE * Sight.RANGE
                || !NavigationTerrain.loaded(player.level(), player.blockPosition(), target)
                || !Protection.permits(player, target) || !claims.acquire(player, target, this)) {
            return fail("distant, protected or claimed");
        }
        int wheat = Farm.slot(player, Items.WHEAT);
        if (wheat < 0) return fail("no wheat");
        var livestock = find(player);
        if (livestock == null || livestock.isInLove() || livestock.isBaby()) return fail("no eligible adult");
        if (animal != null && !animal.equals(livestock.getUUID())) return fail("animal changed");
        animal = livestock.getUUID();
        if (!player.isWithinEntityInteractionRange(livestock, 0) || player.distanceToSqr(livestock) > 2.6 * 2.6) {
            var result = navigator.tick(player, livestock.position(), 2);
            return result == Navigator.Result.WALKING ? Outcome.RUNNING : fail("approach " + result);
        }
        navigator.stop(player);
        if (!player.onGround()) return Outcome.RUNNING;
        if (!Craft.select(player, wheat) || !livestock.isFood(player.getMainHandItem())
                || !player.getMainHandItem().is(Items.WHEAT) || player.isShiftKeyDown()) return fail("cannot select wheat");
        var contact = aim(player, livestock);
        if (contact == null) return fail("interaction obstructed");
        int before = player.getInventory().countItem(Items.WHEAT);
        player.connection.handleInteract(new ServerboundInteractPacket(livestock.getId(), InteractionHand.MAIN_HAND,
                contact.subtract(livestock.position()), false));
        if (!livestock.isInLove() || livestock.getLoveCause() != player
                || player.getInventory().countItem(Items.WHEAT) != before - 1) return fail("feeding unconfirmed");
        detail = "fed one wheat";
        return Outcome.SUCCESS;
    }

    private Animal find(EntityPlayerMPFake player) {
        var candidates = new ArrayList<Animal>();
        player.level().getEntities(EntityTypeTest.forClass(Animal.class), new AABB(target),
                mob -> mob.blockPosition().equals(target) && mob.isAlive(), candidates, 2);
        if (candidates.size() != 1) return null;
        var mob = candidates.getFirst();
        if (mob.isInvisibleTo(player) || !player.hasLineOfSight(mob) || mob.isLeashed()
                || mob.hasCustomName() || mob.isPassenger() || mob.isVehicle()) return null;
        if (mob.getClass() == Cow.class && mob.getType() == EntityTypes.COW) return mob;
        if (mob.getClass() == Sheep.class && mob.getType() == EntityTypes.SHEEP) return mob;
        return null;
    }

    private static Vec3 aim(EntityPlayerMPFake player, Animal target) {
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

    private Outcome fail(String reason) {
        detail = "feed " + reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        navigator.stop(player);
        claims.release(this);
    }
}
