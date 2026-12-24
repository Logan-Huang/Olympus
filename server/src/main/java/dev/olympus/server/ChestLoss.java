package dev.olympus.server;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The books on what a blast has thrown out of a chest: what lies about, and what of it the residents have picked up. */
final class ChestLoss {
    /** Lies around any crater, whether a chest stood there or not. */
    private static final Set<String> RUBBLE = Set.of("dirt", "cobblestone", "cobbled_deepslate", "sand", "gravel", "snowball", "flint",
            "clay_ball", "stick", "wheat_seeds", "gunpowder");

    private ChestLoss() {}

    /**
     * The contents among the things on the ground. Blocks that broke with the chest lie there as well, one by one. They go
     * back into the walls and not into the chest. With a record of the chest nothing beyond it counts.
     *
     * @param known what the record says was in it, or null without a record
     */
    static Map<String, Integer> thrown(List<CraftPlan.Stack> lying, Map<String, Integer> known, Collection<BlockState> broken) {
        var walls = new HashMap<String, Integer>();
        for (var state : broken) walls.merge(BuiltInRegistries.ITEM.getKey(state.getBlock().asItem()).getPath(), 1, Integer::sum);
        var thrown = new HashMap<String, Integer>();
        StorageLedger.totals(lying).forEach((item, count) -> {
            int single = (int) lying.stream().filter(stack -> stack.id().equals(item) && stack.count() == 1).count();
            int own = known != null ? Math.min(count, known.getOrDefault(item, 0))
                    : RUBBLE.contains(item) ? 0 : count - Math.min(single, walls.getOrDefault(item, 0));
            if (own > 0) thrown.put(item, own);
        });
        return thrown;
    }

    /** What has gone from the ground into somebody's pack since the last look is owed to the chest. Burnt, despawned or taken by a player it is not. */
    static void taken(Map<String, Integer> thrown, Map<String, Integer> owed, Map<String, Integer> lyingBefore, Map<String, Integer> lying,
                      Map<String, Integer> heldBefore, Map<String, Integer> held) {
        for (var e : thrown.entrySet()) {
            var item = e.getKey();
            int gone = lyingBefore.getOrDefault(item, 0) - lying.getOrDefault(item, 0), got = held.getOrDefault(item, 0) - heldBefore.getOrDefault(item, 0);
            int count = Math.min(e.getValue(), Math.min(gone, got));
            if (count <= 0) continue;
            owed.merge(item, count, Integer::sum);
            e.setValue(e.getValue() - count);
        }
    }
}
