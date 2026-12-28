package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Ten minutes at a storehouse with wood and sand for the next house and not one stone, before anybody has ordered it. Twelve residents in iron with a pickaxe
 * stand around it and do only what the stock asks of them, or close a hole that somebody has left. How many stones lie in the boxes, how many people did it
 * take at once, and is the ground closed again? {@code -PlabReport=true} only prints the lines.
 */
public final class QuarryProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 12, END = 12_000, STONES = 480;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a hill of stone with a flat top. */
    private static final BlockPos CORNER = new BlockPos(200, 71, 0);
    private static final int DEEP = 24, WIDE = 56;

    private final List<Agent> crew = new ArrayList<>();
    private final Map<Agent, Integer> busy = new LinkedHashMap<>();
    private Tasks tasks;
    private int ticks, age = -60, most, full = -1;

    @Override public int limit() { return END + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (age < -50 && !SiteStage.here(server, crew)) return false;
        if (++age == -50) stage(server, command);
        if (age < 0) return false;
        int working = 0;
        for (var agent : crew) {
            var p = SiteStage.player(server, agent);
            if (tasks.busy(agent)) {
                busy.merge(agent, 1, Integer::sum);
                working++;
                continue;
            }
            if (age % 5 != crew.indexOf(agent) % 5) continue;
            var work = tasks.stockpile.next(p, tasks);
            if (work == null) work = PitLoad.idle(tasks, p);
            if (work == null) continue;
            String name = work.skillName();
            LOG.info("LAB_PACE age={} who={} work={}", age, agent.alias(), name);
            tasks.start(agent, p, UUID.randomUUID(), work, result -> LOG.info("LAB_PACE age={} who={} result={} stones={}", age, agent.alias(), result, p.getInventory().countItem(Items.COBBLESTONE)));
        }
        most = Math.max(most, working);
        int stones = stones(server);
        if (stones >= STONES && full < 0) full = age;
        if (age % 600 == 0) LOG.info("LAB_PROGRESS age={} stones={} working={} open={}", age, stones, working, tasks.claims().pits.open());
        if (age < END) return false;
        int open = tasks.claims().pits.open();
        LOG.info("LAB_RESULT quarry stones={} full={} most={} open={} busy={} sum={}", stones, full, most, open, busy, busy.values().stream().mapToInt(i -> i).sum());
        SiteStage.check(REPORT || stones >= STONES && open == 0 && most <= Stockpile.DIGGERS + 2, "stones=" + stones + " open pits=" + open + " at work=" + most);
        return true;
    }

    private int stones(MinecraftServer server) {
        int stones = 0;
        for (var shelves : tasks.homes.shelves(SiteStage.player(server, crew.getFirst()))) stones += shelves.goods().getOrDefault("cobblestone", 0);
        return stones;
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(CORNER.offset(-WIDE, -DEEP, -WIDE), CORNER.offset(WIDE, 0, WIDE))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            int down = CORNER.getY() - at.getY();
            level.setBlock(at, (down == 0 ? Blocks.GRASS_BLOCK : down < 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        // Enough of everything else, so that nobody goes for it.
        MegabaseProbe.depot(server, level, Map.of("oak_log", 512, "sand", 128), depth -> CORNER);
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            SiteStage.kit(p, new HashMap<>(Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "torch", 8)));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            SiteStage.put(p, CORNER.offset(-8, 1, -4 + 2 * i));
        }
    }
}
