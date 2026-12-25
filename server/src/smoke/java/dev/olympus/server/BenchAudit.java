package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Crafting tables that a crew set up and left standing in the country. Test code only, it changes nothing.
 * The server's own count of placed tables says when one was set up, and only then the cells in reach are read.
 */
final class BenchAudit {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int REACH = 6;
    private record Set(String worker, int tick, String job) {}

    private final Map<String, Integer> placed = new HashMap<>();
    private final Map<BlockPos, Set> tables = new LinkedHashMap<>();
    private int count, unseen;

    void tick(ServerLevel level, String worker, ServerPlayer p, int now, String job) {
        int used = p.getStats().getValue(Stats.ITEM_USED.get(Items.CRAFTING_TABLE));
        Integer before = placed.put(worker, used);
        if (before == null || used <= before) return;
        count += used - before;
        int found = 0;
        for (var pos : BlockPos.betweenClosed(p.blockPosition().offset(-REACH, -REACH, -REACH), p.blockPosition().offset(REACH, REACH, REACH)))
            if (level.getBlockState(pos).is(Blocks.CRAFTING_TABLE) && !tables.containsKey(pos)) {
                tables.put(pos.immutable(), new Set(worker, now, job));
                found++;
            }
        // Put back into a cell that held one before, or packed again within the same tick.
        if (found == 0) unseen++;
    }

    /** @param site the plan of the house, null without one. A table within it belongs to the house. */
    void report(ServerLevel level, String when, AABB site) {
        List<String> outside = new ArrayList<>();
        int inside = 0;
        for (var e : tables.entrySet()) {
            var pos = e.getKey();
            level.getChunk(pos);
            if (!level.getBlockState(pos).is(Blocks.CRAFTING_TABLE)) continue;
            if (site != null && site.contains(Vec3.atCenterOf(pos))) inside++;
            else outside.add(pos.toShortString().replace(" ", "") + " by " + e.getValue().worker() + " at tick " + e.getValue().tick() + " while \"" + e.getValue().job() + "\"");
        }
        LOG.info("BENCHES when={} set_up={} same_cell={} in_the_house={} outside={}", when, count, unseen, inside, outside.size());
        for (var line : outside) LOG.info("BENCHES_LEFT when={} {}", when, line);
    }
}
