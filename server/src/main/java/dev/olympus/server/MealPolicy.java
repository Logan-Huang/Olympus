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

    static boolean timberReady(float health, int food) {
        return health >= 12 && food >= 14 && !low(food, health);
    }

    /** Running stops below these. RUN is where vanilla stops it. The others are for somebody without a meal in the pack. */
    static final int RUN = 7, RESERVE = 10, FAR = 14;

    /**
     * Whether an ordinary way may be run. Forty blocks at a run cost one food, a walk costs nothing. With a meal in the pack
     * nothing has to be saved: it is eaten long before the limit. Without one RESERVE keeps three food for a flight of over
     * a hundred blocks. On a long trip FAR keeps the runner above {@link #low}, so that running alone never ends the trip. The last food above that
     * is for the slopes: whoever still ran with 13 had 12 a moment later and turned round.
     */
    static boolean runs(int food, boolean meal, boolean trip) { return food >= (meal ? RUN : trip ? FAR : RESERVE); }

    static boolean low(int level, float health) {
        return level <= 12 || level < 18 && health <= 12;
    }

    /** Hurt, and too hungry to heal. Not urgent, but it does not get better by itself either. */
    static boolean sore(int level, float health) { return level < 18 && health <= SORE; }
    static final int SORE = 16;

    /**
     * Time for a real meal to be cooked or brought. After that a raw steak is better than another night with open wounds,
     * and so is rotten flesh. It gives four food, and the Hunger it may bring takes back less than one.
     */
    static boolean endured(int waiting) { return waiting >= 1200; }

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
