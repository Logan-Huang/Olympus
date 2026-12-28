package dev.olympus.server;

import dev.olympus.server.CombatPlan.Kind;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * What each vanilla mob is to an agent, keyed by its registered type. An unlisted or modded type
 * is never a target. Identification uses only what a player can see: the mob itself.
 */
final class Hostiles {
    /** {@code shy} mobs (spiders) are calm in daylight and only fought once they show aggression. */
    record Profile(Kind kind, double danger, boolean shy) {}

    private static final Map<EntityType<?>, Profile> PROFILES = new IdentityHashMap<>();

    private Hostiles() {}

    private static void put(EntityType<?> type, Kind kind, double danger) { put(type, kind, danger, false); }

    private static void put(EntityType<?> type, Kind kind, double danger, boolean shy) {
        PROFILES.put(type, new Profile(kind, danger, shy));
    }

    static {
        // Zombies and other walkers.
        put(EntityTypes.ZOMBIE, Kind.MELEE, 1.0);
        put(EntityTypes.HUSK, Kind.MELEE, 1.1);
        put(EntityTypes.DROWNED, Kind.MELEE, 1.1);
        put(EntityTypes.ZOMBIE_VILLAGER, Kind.MELEE, 1.0);
        put(EntityTypes.WITHER_SKELETON, Kind.MELEE, 2.0);
        put(EntityTypes.SPIDER, Kind.MELEE, 1.0, true);
        put(EntityTypes.CAVE_SPIDER, Kind.MELEE, 1.3, true);
        put(EntityTypes.SLIME, Kind.MELEE, 0.8);
        put(EntityTypes.MAGMA_CUBE, Kind.MELEE, 1.0);
        put(EntityTypes.VINDICATOR, Kind.MELEE, 2.2);
        put(EntityTypes.RAVAGER, Kind.MELEE, 4.0);
        put(EntityTypes.SILVERFISH, Kind.MELEE, 0.4);
        put(EntityTypes.ENDERMITE, Kind.MELEE, 0.4);
        put(EntityTypes.HOGLIN, Kind.MELEE, 2.2);
        put(EntityTypes.ZOGLIN, Kind.MELEE, 2.2);
        put(EntityTypes.PIGLIN_BRUTE, Kind.MELEE, 3.0);
        // Archers, casters and throwers.
        put(EntityTypes.SKELETON, Kind.RANGED, 1.3);
        put(EntityTypes.STRAY, Kind.RANGED, 1.4);
        put(EntityTypes.BOGGED, Kind.RANGED, 1.4);
        put(EntityTypes.PARCHED, Kind.RANGED, 1.3);
        put(EntityTypes.PILLAGER, Kind.RANGED, 1.4);
        put(EntityTypes.WITCH, Kind.RANGED, 1.8);
        put(EntityTypes.ILLUSIONER, Kind.RANGED, 1.8);
        put(EntityTypes.EVOKER, Kind.RANGED, 2.0);
        put(EntityTypes.FROSTBITE, Kind.RANGED, 1.2);
        put(EntityTypes.BREEZE, Kind.RANGED, 1.6);
        // Fliers.
        put(EntityTypes.PHANTOM, Kind.FLYING, 1.0);
        put(EntityTypes.VEX, Kind.FLYING, 1.2);
        put(EntityTypes.BLAZE, Kind.FLYING, 1.8);
        put(EntityTypes.GHAST, Kind.FLYING, 2.0);
        put(EntityTypes.CREEPER, Kind.EXPLOSIVE, 2.5);
        // Neutral until they attack. Never provoked.
        put(EntityTypes.ENDERMAN, Kind.NEUTRAL, 2.5);
        put(EntityTypes.PIGLIN, Kind.NEUTRAL, 1.2);
        put(EntityTypes.ZOMBIFIED_PIGLIN, Kind.NEUTRAL, 1.2);
        put(EntityTypes.WOLF, Kind.NEUTRAL, 0.8);
        put(EntityTypes.BEE, Kind.NEUTRAL, 0.3);
        put(EntityTypes.POLAR_BEAR, Kind.NEUTRAL, 2.0);
        put(EntityTypes.LLAMA, Kind.NEUTRAL, 0.3);
        put(EntityTypes.TRADER_LLAMA, Kind.NEUTRAL, 0.3);
        put(EntityTypes.GOAT, Kind.NEUTRAL, 0.5);
        put(EntityTypes.PANDA, Kind.NEUTRAL, 0.8);
        put(EntityTypes.DOLPHIN, Kind.NEUTRAL, 0.5);
        put(EntityTypes.ZOMBIE_NAUTILUS, Kind.NEUTRAL, 1.2);
        put(EntityTypes.CAMEL_HUSK, Kind.NEUTRAL, 0.8);
        put(EntityTypes.SULFUR_CUBE, Kind.NEUTRAL, 0.8);
        // Turrets: fought on sight like any archer. A guardian in open water is only shot or met at the shore.
        put(EntityTypes.GUARDIAN, Kind.RANGED, 2.0);
        put(EntityTypes.SHULKER, Kind.RANGED, 2.0);
        // The only exceptions to attack on sight. Engaging a boss or mini-boss with field gear is suicide.
        put(EntityTypes.WARDEN, Kind.AVOID, 20);
        put(EntityTypes.WITHER, Kind.AVOID, 20);
        put(EntityTypes.ENDER_DRAGON, Kind.AVOID, 20);
        put(EntityTypes.ELDER_GUARDIAN, Kind.AVOID, 6);
        // Hits cannot kill a creaking while its heart lives, and a giant never spawns naturally.
        put(EntityTypes.CREAKING, Kind.AVOID, 3);
        put(EntityTypes.GIANT, Kind.AVOID, 6);
    }

    /** What anyone who has met its kind knows: pace in blocks per tick after a player, health and a bare blow at normal difficulty. */
    private record Body(double pace, double health, double blow) {}
    private static final Body USUAL = new Body(0.13, 20, 4);
    private static final Map<EntityType<?>, Body> BODIES = new IdentityHashMap<>();

    static {
        var walker = new Body(0.117, 20, 3);
        for (var type : java.util.List.of(EntityTypes.ZOMBIE, EntityTypes.HUSK, EntityTypes.DROWNED, EntityTypes.ZOMBIE_VILLAGER))
            BODIES.put(type, walker);
        BODIES.put(EntityTypes.WITHER_SKELETON, new Body(0.138, 20, 4));
        BODIES.put(EntityTypes.SPIDER, new Body(0.2, 16, 2));
        BODIES.put(EntityTypes.CAVE_SPIDER, new Body(0.2, 12, 4)); // With its poison.
        BODIES.put(EntityTypes.VINDICATOR, new Body(0.27, 24, 5));
        BODIES.put(EntityTypes.RAVAGER, new Body(0.2, 100, 12));
        BODIES.put(EntityTypes.SILVERFISH, new Body(0.138, 8, 1));
        BODIES.put(EntityTypes.ENDERMITE, new Body(0.138, 8, 2));
        BODIES.put(EntityTypes.HOGLIN, new Body(0.2, 40, 6));
        BODIES.put(EntityTypes.ZOGLIN, new Body(0.2, 40, 6));
        BODIES.put(EntityTypes.PIGLIN_BRUTE, new Body(0.27, 50, 7));
        BODIES.put(EntityTypes.PIGLIN, new Body(0.27, 16, 5));
        BODIES.put(EntityTypes.ZOMBIFIED_PIGLIN, new Body(0.17, 20, 5));
        BODIES.put(EntityTypes.ENDERMAN, new Body(0.44, 40, 7));
        BODIES.put(EntityTypes.CREEPER, new Body(0.138, 20, 12));
        // Mounts, at the pace of their riders' charge. None of them hits anybody.
        BODIES.put(EntityTypes.ZOMBIE_HORSE, new Body(0.3, 25, 0));
        BODIES.put(EntityTypes.CAMEL_HUSK, new Body(0.28, 32, 0));
        BODIES.put(EntityTypes.CHICKEN, new Body(0.138, 4, 0));
        BODIES.put(EntityTypes.SKELETON_HORSE, new Body(0.2, 15, 0));
    }

    /** How fast it comes after a player. A baby zombie runs half as fast again as its parents. In the saddle the mount sets the pace. */
    static double pace(Mob mob) {
        if (Riders.mount(mob) instanceof Mob mount) return BODIES.getOrDefault(mount.getType(), USUAL).pace();
        double pace = BODIES.getOrDefault(mob.getType(), USUAL).pace();
        return mob.isBaby() && mob instanceof Enemy ? pace * 2.25 : pace;
    }

    /** The usual health of its kind. Never this mob's own. A slime's follows from its size. */
    static double health(Mob mob) {
        if (mob.getType() == EntityTypes.SLIME || mob.getType() == EntityTypes.MAGMA_CUBE)
            return Math.max(1, Math.pow(Math.round(mob.getBbWidth() / 0.52), 2));
        return BODIES.getOrDefault(mob.getType(), USUAL).health();
    }

    /** Health one hit costs before armor, with the weapon in its hand, on this world's difficulty. */
    static double blow(Mob mob) {
        double blow = BODIES.getOrDefault(mob.getType(), USUAL).blow();
        if (mob.getType() == EntityTypes.SLIME || mob.getType() == EntityTypes.MAGMA_CUBE) blow = Math.round(mob.getBbWidth() / 0.52);
        var held = mob.getMainHandItem();
        if (!held.isEmpty()) blow = held.getOrDefault(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY).compute(
                net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, blow, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        // A spear is either thrust like any weapon or carried into somebody at a run.
        if (Riders.spear(mob) instanceof net.minecraft.world.item.component.KineticWeapon spear)
            blow = Math.max(blow, Tilt.blow(BODIES.getOrDefault(mob.getType(), USUAL).blow(), pace(mob), spear.damageMultiplier()));
        return CombatPlan.onDifficulty(blow, mob.level().getDifficulty().getId());
    }

    /** Centre to centre, how far a hit lands on a player. Vanilla grows the mob's box by 0.83 blocks and needs a touch. */
    static double reach(Mob mob) {
        // From the saddle it hits all round the mount. A spear reaches from the eyes of its bearer.
        var mount = Riders.mount(mob);
        double arm = Math.max(mob.getBbWidth(), mount == null ? 0 : mount.getBbWidth()) / 2 + 0.83 + 0.3;
        var range = Riders.spear(mob) == null ? null : Riders.range(mob);
        return range == null ? arm : Math.max(arm, Tilt.reach(range.effectiveMaxRange(mob), range.hitboxMargin(), pace(mob)));
    }

    private static final java.util.Set<EntityType<?>> WEAK = java.util.Set.of(EntityTypes.ZOMBIE, EntityTypes.HUSK,
            EntityTypes.DROWNED, EntityTypes.ZOMBIE_VILLAGER, EntityTypes.SPIDER, EntityTypes.SILVERFISH,
            EntityTypes.ENDERMITE, EntityTypes.SLIME);

    /**
     * Mobs an unarmed worker may still punch: zombies, spiders, silverfish, endermites and a small or
     * medium slime. Never a cave spider's poison, a magma cube's burn or anything that hits harder.
     */
    static boolean weak(Mob mob) {
        if (!WEAK.contains(mob.getType())) return false;
        // A big slime is about two blocks wide and hits for four.
        return mob.getType() != EntityTypes.SLIME || mob.getBbWidth() <= 1.1;
    }

    static Profile profile(Entity entity) { return PROFILES.get(entity.getType()); }

    static boolean listed(EntityType<?> type) { return PROFILES.containsKey(type); }

    /**
     * Never a target and never acceptable in a sweep or line of fire: any player (including
     * the owner and every agent), villagers and traders, golems, tamed animals and armor stands.
     * A named, leashed or otherwise kept mob is also someone's.
     */
    static boolean protectedEntity(Entity entity) {
        if (entity instanceof Player || entity instanceof AbstractVillager || entity instanceof ArmorStand) return true;
        if (entity instanceof AbstractGolem && !(entity instanceof Enemy)) return true;
        if (entity instanceof TamableAnimal pet && pet.isTame()) return true;
        if (entity instanceof AbstractHorse horse && horse.isTamed()) return true;
        return entity instanceof Mob mob && (mob.hasCustomName() || mob.isLeashed());
    }

    /** May a sword sweep or a stray arrow touch this entity? Only another hostile. */
    static boolean expendable(LivingEntity entity) {
        if (protectedEntity(entity)) return false;
        var profile = profile(entity);
        return profile != null && profile.kind() != Kind.NEUTRAL && profile.kind() != Kind.AVOID;
    }
}
