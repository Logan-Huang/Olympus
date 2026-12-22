package dev.olympus.server;

import java.util.List;

/**
 * Pure rules for drinking. A bottle is drunk only when its effect is missing or about to end and it
 * prevents real harm. Bottles are named by vanilla potion id, for example long_fire_resistance.
 */
final class PotionPolicy {
    private PotionPolicy() {}

    static final List<String> FIRE = List.of("fire_resistance", "long_fire_resistance");
    static final List<String> HEALING = List.of("healing", "strong_healing");
    static final List<String> STRENGTH = List.of("strength", "long_strength", "strong_strength");

    /** An effect with this much left is still worth keeping, so another bottle would be wasted. */
    static final int STILL_ACTIVE = 40;
    /** A planned job that starts with at least this much of the effect left needs no new bottle. */
    static final int PLANNED_MARGIN = 600;
    /** Fire this long burns as much as lava or a fire block, about one point each second. */
    static final int LONG_BURN = 120;

    /**
     * While burning or in lava. Water puts the fire out by itself. Lava always calls for a bottle, a long
     * burn too, and a short one only when it would leave four points of health or fewer.
     */
    static boolean fire(boolean lava, boolean inWater, int fireTicks, float health, int resistanceLeft) {
        if (resistanceLeft > STILL_ACTIVE || inWater) return false;
        if (lava) return true;
        if (fireTicks <= 0) return false;
        return fireTicks >= LONG_BURN || health - fireTicks / 20f <= 4;
    }

    /**
     * Instant health in a fight. With full food and saturation, natural regeneration restores a point every
     * half second, so a bottle waits until six. Otherwise it is drunk at eight. Never for less than a four-point gap.
     */
    static boolean heal(float health, float max, boolean fighting, int food, float saturation) {
        if (!fighting || max - health < 4) return false;
        boolean fastRegen = food >= 20 && saturation > 0;
        return health <= 6 || health <= 8 && !fastRegen;
    }

    /** Points of health a bottle restores. */
    static int heals(String potion) {
        return switch (potion) {
            case "healing" -> 4;
            case "strong_healing" -> 8;
            default -> 0;
        };
    }

    /** The bottle that covers the gap with the least overflow. Null when none is carried. */
    static String healing(List<String> carried, float missing) {
        boolean weak = carried.contains("healing");
        boolean strong = carried.contains("strong_healing");
        if (strong && (missing >= 8 || !weak)) return "strong_healing";
        return weak ? "healing" : null;
    }

    /** In an emergency, the shortest bottle that works. Long ones are kept for planned trips. */
    static String emergencyFire(List<String> carried) {
        return carried.contains("fire_resistance") ? "fire_resistance"
                : carried.contains("long_fire_resistance") ? "long_fire_resistance" : null;
    }

    /** Before a planned Nether or lava job, the longest bottle. */
    static String plannedFire(List<String> carried) {
        return carried.contains("long_fire_resistance") ? "long_fire_resistance"
                : carried.contains("fire_resistance") ? "fire_resistance" : null;
    }

    /** Before a boss: the strongest blow first, then the longest. */
    static String strength(List<String> carried) {
        for (var potion : List.of("strong_strength", "long_strength", "strength"))
            if (carried.contains(potion)) return potion;
        return null;
    }

    /** True when the effect left still covers a planned job, so a bottle would be wasted. */
    static boolean covered(int ticksLeft) { return ticksLeft >= PLANNED_MARGIN; }
}
