package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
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
 * Ten minutes at a storehouse for which nobody has ordered anything. Stones, wood and some sand lie in its boxes. Six residents in iron come by one after the other,
 * 1,200 ticks apart: three with 150 stones, one with 64 sand and two with nothing, and each has a few coals for torches. Everybody only does what the stock asks of them,
 * and is away in between. How much stone and glass is there in the end, in the boxes and in the fire, and how long was each one kept there? Somebody's iron
 * smelts in a furnace of their own where the row begins, and it has to be in there at the end. {@code -PlabReport=true} only prints the lines.
 */
public final class HearthProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 6, EACH = 1_200, STAY = 1_000, END = 12_000, BURNT = 200;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a meadow in the air. */
    private static final BlockPos CORNER = new BlockPos(200, 71, 0), AWAY = CORNER.offset(60, 1, 0), OVEN = CORNER.offset(-2, 1, 10);

    private final List<Agent> crew = new ArrayList<>();
    private final Map<Agent, Integer> busy = new LinkedHashMap<>();
    private Tasks tasks;
    private int ticks, age = -60;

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
        // Whoever has been here goes away again, and comes back once everybody had a turn.
        int turn = age / EACH, tick = age % EACH;
        var agent = crew.get(turn % CREW);
        var p = SiteStage.player(server, agent);
        if (tick == 0) {
            if (turn > 0) leave(server, crew.get((turn - 1) % CREW));
            SiteStage.put(p, CORNER.offset(-6, 1, 6));
        }
        if (tick > 20 && tick < STAY && !tasks.busy(agent)) {
            var work = tasks.stockpile.next(p, tasks);
            if (work != null) {
                LOG.info("LAB_PACE age={} who={} pack={}", age, agent.alias(), burnable(p));
                tasks.start(agent, p, UUID.randomUUID(), work, result -> LOG.info("LAB_PACE age={} who={} result={} pack={}", age, agent.alias(), result, burnable(p)));
            }
        }
        if (tasks.busy(agent)) busy.merge(agent, 1, Integer::sum);
        if (age % 1_200 == 0) LOG.info("LAB_PROGRESS age={} boxes={} fire={}", age, boxes(p), fire(p));
        if (age < END) return false;
        var boxes = boxes(p);
        int burnt = boxes.getOrDefault("stone", 0) + boxes.getOrDefault("glass", 0);
        boolean iron = server.overworld().getBlockEntity(OVEN) instanceof FurnaceBlockEntity oven && oven.countItem(Items.IRON_INGOT) == 8;
        LOG.info("LAB_RESULT hearth burnt={} fire={} iron={} boxes={} busy={}", burnt, fire(p), iron, boxes, busy);
        SiteStage.check(iron, "Somebody has been at the furnace with the iron");
        SiteStage.check(REPORT || burnt >= BURNT, "Only " + burnt + " burnt pieces lie in the boxes");
        return true;
    }

    private void leave(MinecraftServer server, Agent agent) {
        var p = SiteStage.player(server, agent);
        if (tasks.busy(agent)) tasks.cancel(agent, p);
        SiteStage.put(p, AWAY.offset(0, 0, 3 * crew.indexOf(agent)));
    }

    private Map<String, Integer> boxes(EntityPlayerMPFake p) {
        var goods = new HashMap<String, Integer>();
        for (var shelves : tasks.homes.shelves(p)) shelves.goods().forEach((item, count) -> goods.merge(item, count, Integer::sum));
        return goods;
    }

    private Map<String, Integer> fire(EntityPlayerMPFake p) {
        var fire = new HashMap<String, Integer>();
        for (var shelves : tasks.homes.shelves(p)) tasks.claims().loads.holding(Hearth.of(shelves.house())).forEach((item, count) -> fire.merge(item, count, Integer::sum));
        return fire;
    }

    private static Map<String, Integer> burnable(EntityPlayerMPFake p) {
        var held = SchematicSupply.held(p);
        held.keySet().retainAll(List.of("cobblestone", "sand", "stone", "glass", "coal", "furnace", "oak_log", "oak_planks"));
        return held;
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(CORNER.offset(-24, -3, -24), CORNER.offset(80, 0, 40))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (at.getY() < CORNER.getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        // Enough for a house, so that nobody looks for more of it. There is no coal, as at the houses of the 26th.
        MegabaseProbe.depot(server, level, Map.of("oak_log", 512, "cobblestone", 512, "sand", 64), depth -> CORNER);
        level.setBlock(OVEN, Blocks.FURNACE.defaultBlockState(), Block.UPDATE_CLIENTS);
        var oven = (FurnaceBlockEntity) level.getBlockEntity(OVEN);
        oven.setItem(0, new ItemStack(Items.RAW_IRON, 8));
        oven.setItem(1, new ItemStack(Items.COAL));
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var pack = new LinkedHashMap<>(Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "coal", 4));
            if (i % 2 == 0) pack.put("cobblestone", 150);
            if (i == 1) pack.putAll(Map.of("sand", 64, "furnace", 1));
            SiteStage.kit(p, pack);
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            SiteStage.put(p, AWAY.offset(0, 0, 3 * i));
        }
    }
}
