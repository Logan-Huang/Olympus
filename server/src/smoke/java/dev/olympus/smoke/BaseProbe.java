package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Separate geometry-only and empty-start fixtures. The full scenario supplies natural terrain only. */
final class BaseProbe {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private final boolean geometryOnly;
    private final boolean civilization;
    private final int[] starts = {0, -7, 7};
    private int next;
    private int ticks;
    private int started;
    private int placements;
    private int checked;
    private BlockPos origin;

    BaseProbe(int phase) {
        geometryOnly = phase == 5;
        civilization = phase == 8;
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        ticks++;
        var level = server.overworld();
        var players = server.getPlayerList();
        if (next < CREW.size()) {
            if (next != players.getPlayerCount()) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), new BlockPos(starts[next], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(next++));
            return false;
        }
        if (players.getPlayerCount() != 3 || players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        var leader = players.getPlayerByName("AI.Atlas");
        if (started == 0) {
            origin = leader.blockPosition().south(4).west();
            for (int i = 0; i < CREW.size(); i++) {
                var player = players.getPlayerByName("AI." + CREW.get(i));
                check(player.getInventory().isEmpty(), "Crew must join empty");
                if (geometryOnly) {
                    player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, i == 0 ? 6 : 12));
                    if (i == 0) {
                        player.getInventory().setItem(1, new ItemStack(Items.OAK_DOOR));
                        player.getInventory().setItem(2, new ItemStack(Items.TORCH));
                    }
                } else {
                    tree(level, player.blockPosition().north(4), i == 0 ? 4 : 3);
                }
            }
            if (!geometryOnly) {
                tree(level, leader.blockPosition().north(7).west(3), 3);
                for (int dx = -4; dx < 4; dx++) level.setBlockAndUpdate(leader.blockPosition().north(10).offset(dx, 0, 0),
                        Blocks.STONE.defaultBlockState());
            }
            if (civilization) {
                for (var name : CREW) command.accept("mode " + name + " civilization");
            } else command.accept("ask Atlas Build us a starter base before nightfall.");
            started = ticks;
            return false;
        }
        int elapsed = ticks - started;
        if (elapsed > (geometryOnly ? 620 : 2900)) {
            command.accept("project");
            for (var name : CREW) command.accept("inspect " + name);
            throw new AssertionError("Project stalled after " + placements + " cells at " + origin);
        }
        if (elapsed % 100 == 0) {
            command.accept("project");
            command.accept("list");
        }
        placements = 0;
        for (int z = 0; z < 4; z++) {
            for (int x = 0; x < 3; x++) {
                for (int y = 0; y < 3; y++) {
                    var block = level.getBlockState(origin.offset(x, y, z));
                    if (y < 2 && x == 1 && (z == 1 || z == 2)) {
                        if (z == 2 && y == 0) {
                            if (block.is(Blocks.TORCH)) placements++;
                        } else check(block.isAir(), "Blocked interior");
                    } else if (x == 1 && z == 0 && y < 2) {
                        if (block.is(Blocks.OAK_DOOR)) placements++;
                    } else if (block.is(Blocks.OAK_PLANKS)) placements++;
                }
            }
        }
        if (placements != 33 || ++checked < 8) return false;
        command.accept("project");
        if (!geometryOnly) {
            var inv = leader.getInventory();
            check(inv.countItem(Items.WOODEN_PICKAXE) == 1 && inv.countItem(Items.TORCH) == 3
                    && inv.countItem(Items.OAK_DOOR) == 2, "Missing crafted items");
            check(level.getBlockState(origin.offset(-1, 0, -3)).is(Blocks.CRAFTING_TABLE)
                    && level.getBlockState(origin.offset(3, 0, -3)).is(Blocks.FURNACE), "Missing stations");
        }
        check(level.getOverworldClockTime() < 12000, "Dusk deadline missed");
        LoggerFactory.getLogger("olympus-test").info("BASE workers=3 emptyStart={} blocks={} ticks={} clock={}",
                !geometryOnly, placements, elapsed, level.getOverworldClockTime());
        for (var name : CREW) command.accept("remove " + name);
        return true;
    }

    private static void tree(ServerLevel level, BlockPos base, int height) {
        for (int y = 0; y < height; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(base.above(height), Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(BlockStateProperties.DISTANCE, 1));
    }
}
