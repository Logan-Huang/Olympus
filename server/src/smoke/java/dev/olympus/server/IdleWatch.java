package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What a crew does while nobody has asked for anything, what lies in its houses when somebody does, and what that did to the woods. Only looks. */
final class IdleWatch {
    private static final int EVERY = 100, STOCK = 1_200, WOODS = 50;
    private final Logger log;
    private final ServerLevel level;
    private final BlockPos middle;
    private final List<Agent> crew;
    private final Initiative initiative;
    private final Tasks tasks;
    private final Map<String, Integer> time = new TreeMap<>();
    private long nanos, longest;
    private int ticks;
    private boolean ordered;

    IdleWatch(Logger log, ServerLevel level, BlockPos middle, List<Agent> crew, Initiative initiative, Tasks tasks) {
        this.log = log;
        this.level = level;
        this.middle = middle;
        this.crew = crew;
        this.initiative = initiative;
        this.tasks = tasks;
        stock("start", 0);
    }

    void tick(MinecraftServer server, int now, boolean asked) {
        if (asked && !ordered) {
            stock("order", now);
            log.info("IDLE time samples={} each={}", time, EVERY);
        }
        ordered |= asked;
        long spent = server.getTickTimesNanos()[Math.floorMod(server.getTickCount() - 1, server.getTickTimesNanos().length)];
        nanos += spent;
        longest = Math.max(longest, spent);
        ticks++;
        if (!ordered && now % EVERY == 0) for (var agent : crew) {
            var p = server.getPlayerList().getPlayer(agent.id());
            var goal = p == null ? null : initiative.goal(agent, "");
            time.merge(p == null ? "absent" : (Civilization.miner(agent) ? "miner " : "") + (tasks.busy(agent) ? "" : "waits ") + (goal == null ? "-" : goal.objective()), 1, Integer::sum);
        }
        if (now % STOCK != 0) return;
        stock("so far", now);
        log.info("IDLE pace tick={} mean={}us longest={}ms", now, nanos / Math.max(1, ticks) / 1000, longest / 1_000_000);
        nanos = longest = 0;
        ticks = 0;
    }

    void stock(String when, int now) {
        var chests = new TreeMap<String, Integer>();
        for (var entry : StockArchive.of(level).entries()) if (entry.crew()) entry.credited().forEach((item, count) -> chests.merge(item, count, Integer::sum));
        int logs = 0, stones = 0, sand = 0, food = 0, low = 20, seen = 0;
        for (var agent : crew) {
            if (!(level.getServer().getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p)) continue;
            for (var stack : p.getInventory().getNonEquipmentItems()) if (stack.is(net.minecraft.tags.ItemTags.LOGS)) logs += stack.getCount();
            stones += p.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE);
            sand += p.getInventory().countItem(net.minecraft.world.item.Items.SAND);
            food += p.getFoodData().getFoodLevel();
            low = Math.min(low, p.getFoodData().getFoodLevel());
            seen++;
        }
        log.info("IDLE stock when=\"{}\" tick={} chests={} packs logs={} stones={} sand={} food={} least={}", when, now, chests, logs, stones, sand,
                Math.round(10f * food / Math.max(1, seen)) / 10f, low);
        gear(when, now);
        if (!when.equals("so far")) woods(when, now);
    }

    /** Metal and gems in the packs, tools and armor better than stone, and how many are how far down. */
    private void gear(String when, int now) {
        int iron = 0, diamonds = 0, coal = 0, under = 0, deep = 0;
        var kit = new TreeMap<String, Integer>();
        for (var agent : crew) {
            if (!(level.getServer().getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p)) continue;
            if (p.getBlockY() < 40) under++;
            if (p.getBlockY() < 0) deep++;
            for (int slot = 0; slot < p.getInventory().getContainerSize(); slot++) {
                var stack = p.getInventory().getItem(slot);
                if (stack.isEmpty()) continue;
                String item = FieldTools.id(stack);
                if (item.equals("raw_iron") || item.equals("iron_ingot")) iron += stack.getCount();
                else if (item.equals("diamond")) diamonds += stack.getCount();
                else if (item.equals("coal")) coal += stack.getCount();
                else if ((item.startsWith("iron_") || item.startsWith("diamond_") || item.equals("shield")) && stack.isDamageableItem()) kit.merge(item, 1, Integer::sum);
            }
        }
        log.info("IDLE gear when=\"{}\" tick={} iron={} diamonds={} coal={} kit={} below40={} below0={}", when, now, iron, diamonds, coal, kit, under, deep);
    }

    /** Trunks that stand on earth under their own leaves, and saplings, within so many blocks. */
    private void woods(String when, int now) {
        int trees = 0, saplings = 0;
        for (int x = -WOODS; x <= WOODS; x++) for (int z = -WOODS; z <= WOODS; z++) {
            if (x * x + z * z > WOODS * WOODS) continue;
            level.getChunk(middle.getX() + x >> 4, middle.getZ() + z >> 4);
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, middle.getX() + x, middle.getZ() + z);
            for (int y = top + 1; y > top - 32; y--) {
                var at = new BlockPos(middle.getX() + x, y, middle.getZ() + z);
                var state = level.getBlockState(at);
                if (state.is(BlockTags.SAPLINGS)) saplings++;
                if (state.is(BlockTags.LOGS) && level.getBlockState(at.below()).is(BlockTags.DIRT)) {
                    trees++;
                    break;
                }
            }
        }
        log.info("IDLE woods when=\"{}\" tick={} trunks={} saplings={} within={}", when, now, trees, saplings, WOODS);
    }
}
