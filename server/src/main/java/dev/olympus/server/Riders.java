package dev.olympus.server;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.Vec3;

/** Mobs in the saddle and mobs with a spear, by what anybody can see of them: the mount, the weapon and how they move. */
final class Riders {
    private Riders() {}

    /** The animal or monster it sits on. Null on foot, in a boat and in a cart. */
    static LivingEntity mount(Entity mob) { return mob.getVehicle() instanceof LivingEntity ride ? ride : null; }

    /**
     * In the saddle of something that is no enemy itself: a zombie horse, a camel husk, a chicken. Only the rider is hit.
     * The mount is peaceful, and a player may want it.
     */
    static boolean spared(Entity mob) {
        var mount = mount(mob);
        return mount != null && !Hostiles.expendable(mount);
    }

    /** A player sits on the same mount. */
    static boolean shared(Entity mob) { return mob.getRootVehicle().hasPassenger(Player.class::isInstance); }

    /** Where to walk to reach it: the ground under the mount. */
    static Vec3 ground(Entity mob) { return mount(mob) == null ? mob.position() : mob.getRootVehicle().position(); }

    static KineticWeapon spear(Mob mob) { return mob.getMainHandItem().get(DataComponents.KINETIC_WEAPON); }

    static AttackRange range(Mob mob) { return mob.getMainHandItem().get(DataComponents.ATTACK_RANGE); }

    /** The spear is lowered for a charge. Its bearer runs somebody down with it. */
    static boolean lowered(Mob mob) { return mob.isUsingItem() && mob.getUseItem().has(DataComponents.KINETIC_WEAPON); }

    /** Blocks it came toward somebody in the last tick by its own motion. Negative for one that rides away. */
    static double approach(Entity from, Entity mob) {
        var root = mob.getRootVehicle();
        return Math.hypot(from.xo - root.xo, from.zo - root.zo) - Math.hypot(from.xo - root.getX(), from.zo - root.getZ());
    }

    /** The same with the steps of both. */
    static double closing(Entity from, Entity mob) {
        var root = mob.getRootVehicle();
        return Math.hypot(from.xo - root.xo, from.zo - root.zo) - Math.hypot(from.getX() - root.getX(), from.getZ() - root.getZ());
    }
}
