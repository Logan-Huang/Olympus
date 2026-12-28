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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Ten minutes at a storehouse with wood and stones for the next house, before anybody has ordered it. Four residents stand far from it with sand in their packs, as
 * those do who are in the mine, and never come. Eight are at home and do only what the stock asks of them. Sand lies fifty blocks from the house. How many panes are
 * done or in the fire when the order would come? At an owner's house 288 sand were in the packs, none in the boxes, and not one pane had been burnt.
 * {@code packs}: 128 sand in the four packs and none in the boxes. {@code half}: 64 in the packs and 64 in the boxes. {@code bits}: none in the packs far away, and ten
 * in each of those at home, who stand thirty blocks from it. {@code -PlabReport=true} only prints the lines.
 */
public final class SandHomeProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = 12, AWAY = 4, END = 12_000, PANES = 88;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final String CASE = System.getProperty("olympus.test.labCase", "packs");
    /** Nobody uses a store under the ground, and the flat world lies deep. So all of it stands on a meadow in the air. */
    private static final BlockPos CORNER = new BlockPos(200, 71, 0);

    private final List<Agent> crew = new ArrayList<>();
    private Tasks tasks;
    private int ticks, age = -60, busy, first = -1;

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
        for (int i = AWAY; i < CREW; i++) {
            var agent = crew.get(i);
            var p = SiteStage.player(server, agent);
            if (tasks.busy(agent)) {
                busy++;
                continue;
            }
            if (age % 5 != i % 5) continue;
            var work = tasks.stockpile.next(p, tasks);
            if (work == null) continue;
            LOG.info("LAB_PACE age={} who={} pack={}", age, agent.alias(), held(server));
            tasks.start(agent, p, UUID.randomUUID(), work, result -> LOG.info("LAB_PACE age={} who={} result={}", age, agent.alias(), result));
        }
        var home = home(server);
        int panes = home.getOrDefault("glass", 0) + fire(server);
        if (first < 0 && panes > 0) first = age;
        if (age % 1_200 == 0) LOG.info("LAB_PROGRESS age={} panes={} fire={} sand={} packs={}", age, panes, fire(server), home.getOrDefault("sand", 0), held(server));
        if (age < END) return false;
        LOG.info("LAB_RESULT sand-home case={} panes={} done={} fire={} first={} sand={} packs={} busy={}", CASE, panes, home.getOrDefault("glass", 0), fire(server), first,
                home.getOrDefault("sand", 0), held(server), busy);
        SiteStage.check(REPORT || panes >= PANES, "Only " + panes + " panes were done or in the fire at the order");
        return true;
    }

    private Map<String, Integer> home(MinecraftServer server) {
        var goods = new HashMap<String, Integer>();
        for (var shelves : tasks.homes.shelves(SiteStage.player(server, crew.getLast()))) shelves.goods().forEach((item, count) -> goods.merge(item, count, Integer::sum));
        return goods;
    }

    private int fire(MinecraftServer server) {
        return tasks.homes.shelves(SiteStage.player(server, crew.getLast())).stream().mapToInt(shelves -> tasks.claims().loads.holding(Hearth.of(shelves.house())).getOrDefault("glass", 0)).sum();
    }

    /** Sand and glass in each pack. */
    private List<Integer> held(MinecraftServer server) {
        return crew.stream().map(agent -> SiteStage.player(server, agent).getInventory()).map(pack -> pack.countItem(Items.SAND) + pack.countItem(Items.GLASS)).toList();
    }

    private void stage(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(CORNER.offset(-40, -3, -24), CORNER.offset(90, 0, 40))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            int x = at.getX() - CORNER.getX(), z = at.getZ() - CORNER.getZ();
            boolean beach = x >= 62 && x < 78 && z >= 0 && z < 21;
            level.setBlock(at, (at.getY() < CORNER.getY() ? Blocks.STONE : beach ? Blocks.SAND : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        // Enough of everything else, so that nobody goes for it.
        var goods = new HashMap<>(Map.of("oak_log", 512, "cobblestone", 512));
        if (CASE.equals("half")) goods.put("sand", 64);
        MegabaseProbe.depot(server, level, goods, depth -> CORNER);
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var pack = new HashMap<>(Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "iron_shovel", 1, "torch", 8));
            int sand = CASE.equals("bits") ? i < AWAY ? 0 : 10 : i >= AWAY ? 0 : CASE.equals("half") ? 16 : 32;
            if (sand > 0) pack.put("sand", sand);
            SiteStage.kit(p, pack);
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            // Those far away stand beside the sand, so that the crew knows it.
            SiteStage.put(p, i < AWAY ? CORNER.offset(60, 1, 2 + 5 * i) : CORNER.offset(CASE.equals("bits") ? -30 : -8, 1, -4 + 2 * i));
        }
    }
}
