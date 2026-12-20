package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Two equipped workers start with their old full reserves and no player orders. */
final class SupplyProbe {
    private int ticks;
    private BlockPos ore, buried, first, second;
    private boolean artemis;
    private boolean ready;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var players = server.getPlayerList();
        var level = server.overworld();
        var home = players.getPlayerByName("AI.Atlas").blockPosition();
        check(++ticks < 2200, "Spare shift stalled");
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), home.east(13), 0, 0));
            command.accept("spawn Hermes");
            return false;
        }
        var runner = players.getPlayerByName("AI.Hermes");
        if (runner == null || !runner.onGround() && !ready) return false;
        if (!artemis) {
            artemis = true;
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), home.west(13), 0, 0));
            command.accept("spawn Artemis");
            return false;
        }
        var ranger = players.getPlayerByName("AI.Artemis");
        if (ranger == null || !ranger.onGround() && !ready) return false;
        if (!ready) {
            first = prepare(runner);
            second = prepare(ranger);
            ranger.getInventory().setItem(7, new ItemStack(Items.WHEAT_SEEDS));
            ore = runner.blockPosition().east(2);
            buried = runner.blockPosition().below();
            level.setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
            level.setBlockAndUpdate(buried, Blocks.IRON_ORE.defaultBlockState());
            command.accept("mode Hermes civilization");
            command.accept("mode Artemis civilization");
            ready = true;
            return false;
        }
        if (ticks % 200 == 0) {
            command.accept("inspect Hermes");
            command.accept("inspect Artemis");
        }
        check(level.getBlockState(buried).is(Blocks.IRON_ORE), "Mined the floor");
        check(ranger.getInventory().countItem(Items.WHEAT_SEEDS) == 1, "Spent a stray seed");
        if (runner.getInventory().countItem(Items.RAW_IRON) == 0
                || runner.getInventory().countItem(Items.OAK_PLANKS) < 32
                || ranger.getInventory().countItem(Items.OAK_PLANKS) < 32) return false;
        check(level.getBlockState(ore).isAir() && runner.getInventory().countItem(Items.RAW_IRON) == 1, "Wrong ore");
        for (int i = 0; i < 4; i++) check(!level.getBlockState(first.above(i)).is(Blocks.OAK_LOG)
                && !level.getBlockState(second.above(i)).is(Blocks.OAK_LOG), "Left part of the tree");
        for (var player : java.util.List.of(runner, ranger)) {
            var pack = player.getInventory();
            check(pack.countItem(Items.OAK_LOG) >= 12 && pack.countItem(Items.OAK_PLANKS) == 32,
                    "Consumed structural reserves");
            check(pack.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.STONE_AXE) && s.getDamageValue() >= 4),
                    "Missing real axe use");
        }
        LoggerFactory.getLogger("olympus-test").info(
                "SUPPLY helpers=2 iron=1 floorIntact=true trunks=2 boards=64 rawLogs=24 seeds=1 ticks={}", ticks);
        return true;
    }

    private BlockPos prepare(ServerPlayer p) {
        var inv = p.getInventory();
        check(inv.isEmpty(), "Expected a fresh helper");
        inv.setItem(0, new ItemStack(Items.OAK_LOG, 12));
        inv.setItem(1, new ItemStack(Items.OAK_PLANKS, 16));
        inv.setItem(2, new ItemStack(Items.STONE_PICKAXE));
        inv.setItem(3, new ItemStack(Items.STONE_AXE));
        inv.setItem(4, new ItemStack(Items.STONE_SHOVEL));
        inv.setItem(5, new ItemStack(Items.STONE_SWORD));
        inv.setItem(6, new ItemStack(Items.BREAD, 4));
        var tree = p.blockPosition().north(3);
        for (int i = 0; i < 4; i++) p.level().setBlockAndUpdate(tree.above(i), Blocks.OAK_LOG.defaultBlockState());
        // A single leaf above the log can fall between two survey pitches after the ore pickup.
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            p.level().setBlockAndUpdate(tree.offset(x, 4, z), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(BlockStateProperties.DISTANCE, 1 + Math.abs(x) + Math.abs(z)));
        return tree;
    }
}
