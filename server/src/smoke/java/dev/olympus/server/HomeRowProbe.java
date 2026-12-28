package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A storehouse after a restart, and nobody has ordered a house. Seven furnaces of the crew stand beside it: four with 32 stones each, one with 16 panes, one with nothing, and
 * one into which somebody else has put eight iron since. The crew's own list says where they stand, and nobody remembers what is in them. Four are at home and do what the old
 * furnaces and the stock ask of them. The stones and the panes have to be in the boxes in the end, the iron where it is, and all seven furnaces still there for the next load.
 * {@code -PlabReport=true} only prints the line.
 */
public final class HomeRowProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 4, ROW = 7, END = 2_000, STONES = 128, PANES = 16, IRON = 8;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a meadow in the air. */
    private static final BlockPos CORNER = new BlockPos(200 + SiteStage.shift, 71, 400);

    private final List<Agent> crew = new ArrayList<>();
    private Tasks tasks;
    private int ticks, age = -60, brought = -1;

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
        for (int i = 0; i < CREW; i++) {
            var agent = crew.get(i);
            if (age % 5 != i || tasks.busy(agent)) continue;
            var p = SiteStage.player(server, agent);
            // In the order in which the manager asks somebody without work.
            var old = tasks.claims().kilns.collect(tasks, p);
            var work = old != null ? old : tasks.stockpile.next(p, tasks);
            if (work == null) continue;
            LOG.info("LAB_PACE age={} who={} clears={}", age, agent.alias(), old != null);
            tasks.start(agent, p, UUID.randomUUID(), work, result -> LOG.info("LAB_PACE age={} who={} result={}", age, agent.alias(), result));
        }
        int stones = 0, panes = 0;
        for (var shelves : tasks.homes.shelves(SiteStage.player(server, crew.getFirst()))) {
            stones += shelves.goods().getOrDefault("stone", 0);
            panes += shelves.goods().getOrDefault("glass", 0);
        }
        if (brought < 0 && stones >= STONES && panes >= PANES) brought = age;
        if (age < END) return false;
        int standing = 0, iron = 0, left = 0;
        for (int i = 0; i < ROW; i++) if (server.overworld().getBlockEntity(at(i)) instanceof FurnaceBlockEntity oven) {
            standing++;
            iron += oven.countItem(Items.IRON_INGOT);
            left += oven.countItem(Items.STONE) + oven.countItem(Items.GLASS);
        }
        LOG.info("LAB_RESULT home-row brought={} stones={} panes={} left={} iron={} standing={}/{}", brought, stones, panes, left, iron, standing, ROW);
        SiteStage.check(REPORT || brought >= 0, "Only " + stones + " stones and " + panes + " panes came into the boxes");
        SiteStage.check(REPORT || standing == ROW, "Only " + standing + " furnaces still stand");
        SiteStage.check(iron == IRON, "Somebody has been at the iron");
        return true;
    }

    private static BlockPos at(int i) { return CORNER.offset(16 + i, 1, 12); }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(CORNER.offset(-24, -3, -24), CORNER.offset(60, 0, 40))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (at.getY() < CORNER.getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        // Enough for a house, so that nobody goes away for more.
        MegabaseProbe.depot(server, level, Map.of("oak_log", 512, "cobblestone", 512), depth -> CORNER);
        var home = tasks.homes.buildings().stream().filter(house -> house.covers(CORNER)).findFirst().orElseThrow();
        for (int i = 0; i < ROW; i++) forgotten(level, at(i), home, i == 0 ? Items.GLASS : i < 5 ? Items.STONE : i == 5 ? Items.AIR : Items.IRON_INGOT, i == 0 ? PANES : i < 5 ? STONES / 4 : IRON);
        // Whoever opens it and moves something leaves such a trace.
        ((StorageMark) level.getBlockEntity(at(ROW - 1))).olympus$revise();
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            SiteStage.kit(p, Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "iron_shovel", 1, "torch", 8));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            SiteStage.put(p, CORNER.offset(16 + 2 * i, 1, 6));
        }
    }

    /** A furnace that the crew has filled beside a house and whose fire is out, as a restart leaves it: marked, on the crew's list, and out of everybody's mind. */
    static void forgotten(ServerLevel level, BlockPos at, HomeStores.Building home, Item product, int count) {
        level.setBlock(at, Blocks.FURNACE.defaultBlockState(), Block.UPDATE_CLIENTS);
        var oven = (FurnaceBlockEntity) level.getBlockEntity(at);
        if (product != Items.AIR) oven.setItem(2, new ItemStack(product, count));
        ((StorageMark) oven).olympus$placed(Long.MIN_VALUE);
        FieldKilns.leave(level, at, product != Items.AIR);
        KilnArchive.of(level).add(at, SiteKiln.pos(Hearth.of(home)), at.north());
        // As at the start of a server. Somebody without work may have read the list before the scene stood.
        StockProbe.tasks().homes.recalled = false;
    }
}
