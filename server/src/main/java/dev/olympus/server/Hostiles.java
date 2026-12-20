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
