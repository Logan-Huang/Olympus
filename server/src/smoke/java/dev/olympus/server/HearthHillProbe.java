package dev.olympus.server;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The furnaces beside a storehouse on a slope. At five of eight houses of the 29th December in world 6 nobody lit one before the order, though 119 sand lay in the boxes: the ground
 * at the corner for the row is two blocks lower than the floor of the house, nobody on the porch sees it, and they walked to a point in the air until the way ran out. The same storehouse
 * at the same place with stones, sand and wood in it, and four of a crew of six in iron who come home one after the other, 1,000 ticks each. After the first two at least 96 pieces, all of
 * the sand, have to be in the fire or done. {@code :server:smokeOrdinaryStudio -PsiteLab=HearthHillProbe -PwildernessSeed=6 -PlabCase=-74,70,478}, also seed 2 at -78,71,-24 and, where it always
 * worked, seed 3 at -10,71,-40. {@code -PlabReport=true} only prints the lines.
 */
public final class HearthHillProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final int CREW = 6, TURNS = 4, EACH = 1_000, BURNT = 96;

    private final List<Agent> crew = new ArrayList<>();
    private final BlockPos corner;
    private int waited, age, first = -1, second;

    public HearthHillProbe() {
        var at = System.getProperty("olympus.test.labCase", "-74,70,478").split(",");
        corner = new BlockPos(Integer.parseInt(at[0].trim()), Integer.parseInt(at[1].trim()), Integer.parseInt(at[2].trim()));
        for (var slot : Roster.SLOTS.subList(0, CREW)) crew.add(new Agent(slot, slot));
    }

    @Override public int limit() { return TURNS * EACH + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (waited == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var agent : crew) command.accept("spawn " + agent.alias());
        }
        if (waited >= 0) {
            SiteStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, crew)) return false;
            waited = -1;
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
            MegabaseProbe.depot(server, level, Map.of("oak_log", 512, "cobblestone", 512, "sand", 96), depth -> CrewStart.bed(level, corner));
            for (int i = 0; i < CREW; i++) {
                var p = SiteStage.player(server, crew.get(i));
                command.accept("mode " + crew.get(i).alias() + " manual");
                command.accept("combat " + crew.get(i).alias() + " false");
                SiteStage.kit(p, Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "coal", 4));
                p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
                SiteStage.put(p, away(level, i));
            }
            for (int z = -8; z <= 16; z++) {
                var line = new StringBuilder();
                for (int x = -8; x <= 20; x++) line.append(String.format("%4d", level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, corner.getX() + x, corner.getZ() + z)));
                LOG.info("LAB_HILL z={}{}", corner.getZ() + z, line);
            }
            server.tickRateManager().setTickRate(200);
            return false;
        }
        var tasks = StockProbe.tasks();
        // The country has to be there first.
        if (++age <= 400) return false;
        int tick = (age - 401) % EACH, turn = (age - 401) / EACH;
        if (tick == 0 && turn > 0) {
            var before = crew.get(turn - 1);
            var p = SiteStage.player(server, before);
            if (tasks.busy(before)) tasks.cancel(before, p);
            SiteStage.put(p, away(level, turn - 1));
            int burnt = burnt(tasks, p);
            if (turn == 2) second = burnt;
            LOG.info("LAB_PROGRESS turn={} burnt={} fire={} boxes={}", turn, burnt, fire(tasks, p), boxes(tasks, p));
        }
        if (turn >= TURNS) {
            LOG.info("LAB_RESULT scene=hearth-hill corner={} first={} afterTwo={}", corner.toShortString(), first, second);
            SiteStage.check(Boolean.getBoolean("olympus.test.labReport") || second >= BURNT, "Only " + second + " pieces in the fire or done after two of them");
            return true;
        }
        var agent = crew.get(turn);
        var p = SiteStage.player(server, agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + agent.alias());
        // Before the door, as somebody who has just put a load into the boxes.
        if (tick == 0) SiteStage.put(p, corner.offset(12, 1, 1));
        if (tick > 20 && !tasks.busy(agent)) {
            var work = tasks.stockpile.next(p, tasks);
            if (work != null) {
                int at = age;
                LOG.info("LAB_PACE tick={} who={} at={}", tick, agent.alias(), p.blockPosition().toShortString());
                tasks.start(agent, p, UUID.randomUUID(), work, end -> LOG.info("LAB_PACE who={} took={} {} \"{}\" at={}", agent.alias(), age - at, end.status(), end.detail(), p.blockPosition().toShortString()));
            }
        }
        if (first < 0 && burnt(tasks, p) > 0) first = age - 401;
        return false;
    }

    private BlockPos away(net.minecraft.server.level.ServerLevel level, int number) { return CrewStart.ground(level, corner.getX() + 24, corner.getZ() + 4 * number); }

    private static int burnt(Tasks tasks, carpet.patches.EntityPlayerMPFake p) {
        var boxes = boxes(tasks, p);
        return fire(tasks, p).values().stream().mapToInt(Integer::intValue).sum() + boxes.getOrDefault("stone", 0) + boxes.getOrDefault("glass", 0);
    }

    private static Map<String, Integer> boxes(Tasks tasks, carpet.patches.EntityPlayerMPFake p) {
        var goods = new HashMap<String, Integer>();
        for (var shelves : tasks.homes.shelves(p)) shelves.goods().forEach((item, count) -> goods.merge(item, count, Integer::sum));
        return goods;
    }

    private static Map<String, Integer> fire(Tasks tasks, carpet.patches.EntityPlayerMPFake p) {
        var fire = new HashMap<String, Integer>();
        for (var shelves : tasks.homes.shelves(p)) tasks.claims().loads.holding(Hearth.of(shelves.house())).forEach((item, count) -> fire.merge(item, count, Integer::sum));
        return fire;
    }
}
