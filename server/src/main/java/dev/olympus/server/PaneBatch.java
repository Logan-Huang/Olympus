package dev.olympus.server;

import java.util.Map;

/** One transfer that completes a single pane recipe. Ties follow the site's stable crew order. */
record PaneBatch<T>(T receiver, T donor, int missing) {
    /** Leave plain glass with its owners until its own placements are paid. */
    static boolean needed(Map<String, Integer> remaining, int reserved) {
        return remaining.getOrDefault("glass_pane", 0) > 0 && reserved == 0 && remaining.getOrDefault("glass", 0) <= 0;
    }

    /** A bench, storage, furnace setup or a sand trip can require space outside the yard. */
    static boolean needsYardExit(Map<String, Integer> pack, boolean maker, boolean heavy, boolean fieldReady) {
        return maker || heavy || fieldReady
                || SmeltPlan.product("glass_pane").raw().stream().anyMatch(raw -> pack.getOrDefault(raw, 0) > 0);
    }

    static <T> PaneBatch<T> split(Map<T, Integer> packs) {
        int batch = SmeltPlan.product("glass_pane").in();
        T receiver = null, donor = null;
        int most = 0, second = 0;
        for (var entry : packs.entrySet()) {
            int held = entry.getValue();
            if (held >= batch) return null;
            if (held > most) {
                donor = receiver;
                second = most;
                receiver = entry.getKey();
                most = held;
            } else if (held > second) {
                donor = entry.getKey();
                second = held;
            }
        }
        return most + second < batch ? null : new PaneBatch<>(receiver, donor, batch - most);
    }
}
