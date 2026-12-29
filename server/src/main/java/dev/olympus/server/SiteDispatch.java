package dev.olympus.server;

import java.util.Map;

/** Decisions at the boundary between local errands and long timber expeditions. */
final class SiteDispatch {
    private SiteDispatch() {}

    static int recallAt(SupplyPlan.Load load) {
        if (load.quick() || !load.item().endsWith("_log")) return SupplyPlan.FEW;
        return Math.clamp(load.count(), SupplyPlan.FEW, SupplyPlan.HANDFUL);
    }

    /** Keep the worker who can pay for the last batch near the bench.
     * A spare plank alone must not tie up every potential scout. */
    static boolean keepsSlabStock(Map<String, Integer> remaining, Map<String, Integer> pack) {
        for (String wood : CraftPlan.woods()) {
            int slabs = remaining.getOrDefault(wood + "_slab", 0);
            if (slabs <= 0 || slabs > 6) continue;
            if (pack.getOrDefault(wood + "_slab", 0) > 0
                    || pack.getOrDefault(wood + "_planks", 0) >= 3
                    || pack.getOrDefault(StudioTimber.log(wood), 0) > 0) return true;
        }
        return false;
    }
}
