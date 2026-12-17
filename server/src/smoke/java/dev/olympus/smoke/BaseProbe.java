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
    private final boolean rotated;
    private final boolean imported;
    private final boolean relief;
    private final int[] starts = {0, -7, 7};
    private int next;
    private int ticks;
    private int started;
    private int placements;
    private int checked;
    private BlockPos origin;

    BaseProbe(int phase) {
        rotated = phase == 9;
        imported = phase == 10;
        relief = phase == 16;
        geometryOnly = phase == 5 || rotated || relief;
        civilization = phase == 8;
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        ticks++;
        var level = server.overworld();
        var players = server.getPlayerList();
        if (next < CREW.size()) {
            if (next != players.getPlayerCount()) return false;
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), rotated ? new BlockPos(0, -60, starts[next]) : new BlockPos(starts[next], -60, 0), 0, 0));
            command.accept("spawn " + CREW.get(next++));
            return false;
        }
        if (players.getPlayerCount() != 3 || players.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
        var leader = players.getPlayerByName("AI.Atlas");
        int width = rotated ? 5 : 3;
        int depth = rotated ? 5 : 4;
        if (started == 0) {
            if (imported && ticks < 30) return false;
            origin = rotated ? leader.blockPosition().north(2).west(8) : leader.blockPosition().south(4).west();
            for (int i = 0; i < CREW.size(); i++) {
                var player = players.getPlayerByName("AI." + CREW.get(i));
                check(player.getInventory().isEmpty(), "Crew must join empty");
                if (relief && i == 1) {
                    // A helper starts in an enclosed fixture and cannot gather or travel.
                    for (int y = 0; y < 3; y++) {
                        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                            level.setBlockAndUpdate(player.blockPosition().above(y).relative(dir), Blocks.STONE.defaultBlockState());
                        }
                    }
                    level.setBlockAndUpdate(player.blockPosition().above(2), Blocks.STONE.defaultBlockState());
                } else if (geometryOnly) {
                    if (relief && i == 2) tree(level, player.blockPosition().north(4), 3);
                    player.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, i == 0 ? depth + 2 : rotated ? 24 : 12));
                    if (i == 0) {
                        player.getInventory().setItem(1, new ItemStack(Items.OAK_DOOR));
                        player.getInventory().setItem(2, new ItemStack(Items.TORCH));
                    }
                } else {
                    tree(level, player.blockPosition().north(4), i == 0 ? 4 : 3);
                }
            }
            if (!geometryOnly) {
                // Low grass obscures the center of the station floor from the middle of the yard.
                level.setBlockAndUpdate(origin.north(3), Blocks.SHORT_GRASS.defaultBlockState());
                level.setBlockAndUpdate(origin.north(3).east(2), Blocks.SHORT_GRASS.defaultBlockState());
                tree(level, leader.blockPosition().north(7).west(3), 3);
                for (int dx = -4; dx < 4; dx++) level.setBlockAndUpdate(leader.blockPosition().north(10).offset(dx, 0, 0),
                        Blocks.STONE.defaultBlockState());
            }
            if (geometryOnly && !rotated) {
                level.setBlockAndUpdate(origin.south(3), Blocks.LEAF_LITTER.defaultBlockState());
                level.setBlockAndUpdate(origin.south(2), Blocks.SHORT_GRASS.defaultBlockState());
                level.setBlockAndUpdate(origin.south(3).east(2), Blocks.LEAF_LITTER.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.EAST));
            }
            if (rotated || imported) {
                if (rotated) command.accept("design 5 5 oak 1");
                command.accept("project");
                command.accept("build Atlas Hermes Athena");
            } else if (civilization) {
                for (var name : CREW) command.accept("mode " + name + " civilization");
            } else command.accept("ask Atlas Build us a starter base before nightfall.");
            started = ticks;
            return false;
        }
        int elapsed = ticks - started;
        if (elapsed > (geometryOnly && !relief ? 1200 : 2900)) {
            command.accept("project");
            for (var name : CREW) command.accept("inspect " + name);
            throw new AssertionError("Project stalled after " + placements + " cells at " + origin);
        }
        if (elapsed % 100 == 0) {
            command.accept("project");
            command.accept("list");
        }
        placements = 0;
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < 3; y++) {
                    var block = level.getBlockState(rotated ? origin.offset(depth - z - 1, y, x) : origin.offset(x, y, z));
                    if (y < 2 && x > 0 && x < width - 1 && z > 0 && z < depth - 1) {
                        if (x == width / 2 && z == depth - 2 && y == 0) {
                            if (block.is(Blocks.TORCH)) placements++;
                        } else check(block.isAir(), "Blocked interior");
                    } else if (x == width / 2 && z == 0 && y < 2) {
                        if (block.is(Blocks.OAK_DOOR)) placements++;
                    } else if (block.is(Blocks.OAK_PLANKS)) placements++;
                }
            }
        }
        if (placements != width * depth + 4 * (width + depth - 2) + 1 || ++checked < 12) return false;
        command.accept("project");
        if (!geometryOnly) {
            var inv = leader.getInventory();
            check(inv.countItem(Items.WOODEN_PICKAXE) == 1 && inv.countItem(Items.TORCH) == 3
                    && inv.countItem(Items.OAK_DOOR) == 2, "Missing crafted items");
            check(level.getBlockState(origin.offset(-1, 0, -3)).is(Blocks.CRAFTING_TABLE)
                    && level.getBlockState(origin.offset(3, 0, -3)).is(Blocks.FURNACE), "Missing stations");
        }
        if (relief) {
            check(players.getPlayerByName("AI.Hermes").getInventory().isEmpty(), "Blocked player acquired items");
            check(players.getPlayerByName("AI.Athena").getInventory().countItem(Items.OAK_PLANKS) == 0,
                    "Relief worker did not spend both allocations");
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
