package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Spend only receipted crew stock. A visit is optional: an empty chest or a stale
 * report leads back to the normal mining plan, never an unverified inventory credit. */
final class IronStock {
    private record Search(int deficit, boolean rawOnly, int until, Set<BlockPos> tried) {}
    private final Map<Agent, Search> searches = new HashMap<>();

    Skill supplement(Agent agent, EntityPlayerMPFake p, Tasks tasks, int goal, boolean rawOnly) {
        var pack = p.getInventory();
        int needed = goal - pack.countItem(Items.RAW_IRON) - (rawOnly ? 0 : pack.countItem(Items.IRON_INGOT));
        if (needed <= 0 || pack.getFreeSlot() < 0 || tasks.claims().inYard(p.blockPosition())) return null;
        int now = p.level().getServer().getTickCount();
        var search = searches.get(agent);
        if (search == null || search.deficit() != needed || search.rawOnly() != rawOnly || now >= search.until()) {
            search = new Search(needed, rawOnly, now + 1200, new HashSet<>());
            searches.put(agent, search);
        }
        if (!rawOnly) {
            var ready = tasks.furnishings.withdraw(agent, p, tasks, search.tried(),
                    new StockRun.Need(0, 0, "iron_ingot", needed));
            if (ready != null) return ready;
        }
        return tasks.furnishings.withdraw(agent, p, tasks, search.tried(),
                new StockRun.Need(0, 0, "raw_iron", needed));
    }
}
