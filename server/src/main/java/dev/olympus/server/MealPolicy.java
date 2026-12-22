package dev.olympus.server;

import java.util.Set;

/** Shared by self-care, relief requests and answers about food. */
final class MealPolicy {
    private MealPolicy() {}

    /** Only leaf litter or the smallest common pile above a full working stack. */
    static int surplus(java.util.List<CraftPlan.Stack> pack) {
        if (pack.size() != 36 || pack.contains(CraftPlan.Stack.EMPTY)) return -1;
        var totals = StorageLedger.totals(pack);
        int best = -1, cost = Integer.MAX_VALUE;
        for (int i = 0; i < pack.size(); i++) {
            var stack = pack.get(i);
            int score = switch (stack.id()) {
                case "leaf_litter" -> stack.count();
                case "cobblestone", "cobbled_deepslate", "dirt" ->
                        totals.get(stack.id()) - stack.count() >= 64 ? 64 + stack.count() : Integer.MAX_VALUE;
                default -> Integer.MAX_VALUE;
            };
            if (score < cost) { best = i; cost = score; }
        }
        return best;
    }

    static final Set<String> READY = Set.of("bread", "cooked_beef", "cooked_chicken", "cooked_salmon",
            "cooked_cod", "cooked_mutton", "cooked_porkchop", "cooked_rabbit", "baked_potato", "apple", "carrot",
            "golden_carrot", "beetroot", "sweet_berries", "glow_berries", "pumpkin_pie", "dried_kelp", "cookie", "melon_slice");

    // Reserve substantial meals. Snacks can still be eaten right away.
    static final java.util.List<String> RATIONS = java.util.List.of("cooked_beef", "cooked_porkchop", "cooked_salmon",
            "cooked_mutton", "cooked_chicken", "bread", "baked_potato", "cooked_cod", "cooked_rabbit",
            "pumpkin_pie", "apple", "carrot");

    // A miner can be hundreds of blocks from the next meal. Save the first
    // two portions for the cook and pack more only for an equipped miner.
    static int reserve(boolean miner, boolean advanced) { return miner && advanced ? 6 : 2; }

    static int seedGift(int seeds, boolean planted, boolean exhausted) {
        if (planted) return Math.max(0, seeds - 2);
        // Keep batches that are closer to complete. Pool the small finds
        // only once a clearing has actually run out of grass.
        return exhausted && seeds <= GardenLayout.SEEDS / 2 ? seeds : 0;
    }

    static boolean low(int level, float health) {
        return level <= 12 || level < 18 && health <= 12;
    }

    static boolean critical(int level, float health) {
        return level == 0 || health <= 6 && level < 18;
    }

    // Reflexes handles critical injuries. A wounded surface miner can
    // still work but cannot regenerate below 18 food. Give the household
    // time to offer a meal and let natural healing start after eating.
    static boolean wounded(float health) { return health > 6 && health < 10; }

    record Break(int start, boolean fed) {
        boolean active(int tick) { return tick >= start && tick - start < 360; }
        boolean retry(int tick) { return tick - start >= 2400; }
        // A trip to a field or a late delivery can use up the first stop.
        // Allow one recovery period after a meal, even if food dips again.
        boolean renew(int tick, int food) { return retry(tick) || !fed && food >= 18; }
    }

    /** Meals a worker takes along before a long job. Raw meat counts: it is a meal at the next furnace. */
    static final int PACKED = 2;

    static boolean packed(int ready, int raw) { return ready + raw >= PACKED; }

    /** A miner this hurt with nothing to eat only gets weaker below. The way up is the way to a meal. */
    static boolean retire(int level, float health, boolean food) {
        return level < 18 && health < 10 && !food;
    }

    /** Half dead, unable to heal and nothing in the pack. One arrow or one fuse decides the next fight. */
    static boolean frail(int level, float health, boolean food) {
        return level < 18 && health <= 10 && !food;
    }

    /** Below 18 food a wound never closes. Rotten flesh feeds more than its Hunger takes back, so a
     * hurt worker who found nothing better for half a minute eats it, long before starvation. */
    static boolean festering(int level, float health, int waited) {
        return waited >= 600 && level < 18 && health <= 12;
    }

    /** A fifth of the health missing and no way to heal. The rotten flesh of the last zombie closes that wound as well. */
    static boolean unhealed(int level, float health) { return level < 18 && health <= 16; }

    static boolean makesDo(int level, float health, int waited) { return waited >= 600 && unhealed(level, health); }

    // Wait for safe meals and donors before risking Hunger. A stranded
    // miner should not have to hit zero food or take starvation damage.
    static boolean stranded(int level, float health, int waiting) {
        return waiting >= 600 && (critical(level, health) || level <= 6);
    }

    record Miss(int tick, int delay) {
        static Miss after(Miss previous, int now) {
            int next = previous == null || now - previous.tick > 2400 ? 200 : Math.min(1200, previous.delay * 2);
            return new Miss(now, next);
        }

        boolean ready(int now) { return now - tick >= delay; }
    }
}
