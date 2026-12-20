package dev.olympus.server;

import java.util.Set;

/** Shared by self-care, relief requests and answers about food. */
final class MealPolicy {
    private MealPolicy() {}

    static final Set<String> READY = Set.of("bread", "cooked_beef", "cooked_chicken", "cooked_salmon",
            "cooked_cod", "cooked_mutton", "cooked_porkchop", "cooked_rabbit", "baked_potato", "apple", "carrot",
            "golden_carrot", "beetroot", "sweet_berries", "glow_berries", "pumpkin_pie", "dried_kelp", "cookie", "melon_slice");

    static boolean low(int level, float health) {
        return level <= 12 || level < 18 && health <= 12;
    }
}
