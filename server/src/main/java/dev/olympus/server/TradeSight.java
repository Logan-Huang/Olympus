package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class TradeSight {
    private TradeSight() {}

    static boolean visible(EntityPlayerMPFake player, Entity target) {
        return target.level() == player.level() && target.isAlive() && !target.isInvisibleTo(player)
                && player.distanceToSqr(target) <= 12 * 12
                && NavigationTerrain.loaded(player.level(), player.blockPosition(), target.blockPosition())
                && Protection.permits(player, target.blockPosition()) && player.hasLineOfSight(target);
    }

    static <T extends Mob> List<T> nearby(EntityPlayerMPFake player, Class<T> type) {
        var candidates = new ArrayList<T>();
        player.level().getEntities(EntityTypeTest.forClass(type), player.getBoundingBox().inflate(12),
                entity -> entity.getClass() == type, candidates, 12);
        return candidates.stream().filter(target -> visible(player, target))
                .filter(target -> !target.isBaby() && !target.isPassenger() && !target.isVehicle()
                        && !target.isLeashed() && !target.isSleeping())
                .sorted(Comparator.comparingDouble(player::distanceToSqr)).toList();
    }

    static boolean interact(EntityPlayerMPFake player, Mob target, Claims claims, Skill owner) {
        if (!Farm.ready(player) || !player.onGround() || player.isShiftKeyDown()
                || target.isBaby() || target.isSleeping() || target.isPassenger() || target.isVehicle()
                || target.isLeashed() || !visible(player, target)) return false;
        var contact = EntityReach.aim(player, target);
        if (contact == null || !claims.acquire(player, target.blockPosition(), owner)) return false;
        player.connection.handleInteract(new ServerboundInteractPacket(target.getId(), InteractionHand.MAIN_HAND,
                contact.subtract(target.position()), false));
        return true;
    }
}
