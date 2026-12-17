package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.skeleton.Stray;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.Set;

/** One opt-in counterstrike per recent direct hit. Never acquire or pursue a target. */
final class MeleeDefense {
    enum Result { WAIT, HIT, BLOCKED }
    private static final Set<Item> AXES = Set.of(Items.WOODEN_AXE, Items.COPPER_AXE, Items.STONE_AXE,
            Items.GOLDEN_AXE, Items.IRON_AXE, Items.DIAMOND_AXE, Items.NETHERITE_AXE);
    private int answered;

    MeleeDefense(EntityPlayerMPFake player) {
        // Do not answer a stale hit after stop/resume or a dimension change.
        answered = player.getLastHurtByMobTimestamp();
    }

    Mob attacker(EntityPlayerMPFake player, boolean enabled) {
        int stamp = player.getLastHurtByMobTimestamp();
        if (stamp == answered) return null;
        var source = player.getLastDamageSource(12);
        if (enabled && player.getHealth() > 8 && player.getFoodData().getFoodLevel() > 0
                && source != null && source.getDirectEntity() instanceof Mob mob
                && source.getEntity() == mob && player.getLastHurtByMob() == mob && eligible(player, mob)) return mob;
        answered = stamp;
        return null;
    }

    private static boolean eligible(EntityPlayerMPFake player, Mob mob) {
        if (mob.level() != player.level() || !mob.isAlive() || mob.isInvisible() || mob.hasCustomName()
                || mob.isPassenger() || mob.isVehicle() || mob.isLeashed() || player.isAlliedTo(mob)
                || !player.canAttack(mob) || !mob.isPickable() || player.distanceToSqr(mob) > 9
                || Protection.blocked(player.level(), mob.blockPosition())
                || !player.level().getWorldBorder().isWithinBounds(mob.getBoundingBox())
                || !NavigationTerrain.loaded(player.level(), player.blockPosition(), mob.blockPosition())
                || !player.hasLineOfSight(mob)) return false;
        // Both the class and the registered identity must match. Do not generalize to Enemy,
        // which includes neutral mobs, or to subclasses supplied by other mods.
        return (mob.getClass() == Zombie.class && mob.getType() == EntityTypes.ZOMBIE)
                || (mob.getClass() == Husk.class && mob.getType() == EntityTypes.HUSK)
                || (mob.getClass() == Drowned.class && mob.getType() == EntityTypes.DROWNED)
                || (mob.getClass() == Skeleton.class && mob.getType() == EntityTypes.SKELETON)
                || (mob.getClass() == Stray.class && mob.getType() == EntityTypes.STRAY)
                || (mob.getClass() == WitherSkeleton.class && mob.getType() == EntityTypes.WITHER_SKELETON);
    }

    Result counter(EntityPlayerMPFake player, Mob mob) {
        if (!player.onGround()) return Result.WAIT;
        var held = player.getMainHandItem();
        // An empty hand or a plain axe cannot sweep or pierce bystanders.
        if (!held.isEmpty() && (!AXES.contains(held.getItem()) || !held.getComponentsPatch().isEmpty())) {
            int free = player.getInventory().getFreeSlot();
            if (free >= 0 && Craft.select(player, free) && player.getMainHandItem().isEmpty()) return Result.WAIT;
            answered = player.getLastHurtByMobTimestamp();
            return Result.BLOCKED;
        }
        if (player.getAttackStrengthScale(0) < 1 || player.cannotAttackWithItem(held, 0)) return Result.WAIT;
        answered = player.getLastHurtByMobTimestamp();
        if (player.isUsingItem() || player.containerMenu != player.inventoryMenu || !eligible(player, mob)
                || !player.isWithinAttackRange(held, mob.getBoundingBox(), 0) || !aim(player, mob)) return Result.BLOCKED;
        int before = mob.hurtTime;
        player.connection.handleAttack(new ServerboundAttackPacket(mob.getId()));
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        var damage = mob.getLastDamageSource(0);
        return damage != null && damage.getDirectEntity() == player && (mob.hurtTime > before || !mob.isAlive())
                ? Result.HIT : Result.BLOCKED;
    }

    private static boolean aim(EntityPlayerMPFake player, Mob target) {
        Survival.inputs(player).lookAt(target.getBoundingBox().getCenter());
        player.setYHeadRot(player.getYRot());
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1).scale(Math.min(3, player.entityInteractionRange())));
        var contact = target.getBoundingBox().clip(eye, end).orElse(null);
        if (contact == null) return false;
        var block = Sight.ray(player, contact);
        if (block == null || block.getType() != HitResult.Type.MISS) return false;
        var obstacles = new ArrayList<Entity>();
        player.level().getEntities(EntityTypeTest.forClass(Entity.class), new AABB(eye, contact).inflate(0.5),
                other -> {
                    if (other == player || other == target || !other.isPickable()) return false;
                    var box = other.getBoundingBox().inflate(other.getPickRadius());
                    return box.contains(eye) || box.clip(eye, contact).isPresent();
                }, obstacles, 1);
        return obstacles.isEmpty();
    }
}
