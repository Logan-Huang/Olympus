package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** Isolated resource hillside. Only the terrain is supplied. No equipment, no manual jobs. */
final class MiningProbe {
    private int ticks;
    private int found;
    private boolean timber, wooden, stone, raw, ingot, iron;
    private BlockPos start;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            check(inv.isEmpty(), "Miner needs to start with an empty inventory");
            start = new BlockPos(p.getBlockX(), -41, p.getBlockZ());
            var level = p.level();
            for (int x = -7; x <= 26; x++) for (int z = -7; z <= 7; z++) {
                for (int y = -9; y <= (x < 4 ? -1 : 3); y++) {
                    var block = x >= 13 && x <= 15 && y == 0 ? Blocks.IRON_ORE
                            : x == 18 && y <= 0 ? Blocks.DIAMOND_ORE : Blocks.STONE;
                    level.setBlockAndUpdate(start.offset(x, y, z), block.defaultBlockState());
                }
            }
            for (var base : new BlockPos[]{start.west(2), start.west(2).north(3), start.west(2).south(3)}) {
                for (int i = 0; i < 4; i++) level.setBlockAndUpdate(base.above(i), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(base.above(4), Blocks.OAK_LEAVES.defaultBlockState()
                        .setValue(BlockStateProperties.DISTANCE, 1));
            }
            if (Boolean.getBoolean("olympus.test.caveRoute")) {
                for (int z = 1; z <= 7; z++) for (int x = -1; x <= 1; x++)
                    level.setBlockAndUpdate(start.offset(x, 3, -z), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(start.north(6).above(), Blocks.DIAMOND_ORE.defaultBlockState());
                inv.add(new net.minecraft.world.item.ItemStack(Items.IRON_PICKAXE));
                inv.add(new net.minecraft.world.item.ItemStack(Items.OAK_PLANKS, 32));
                inv.add(new net.minecraft.world.item.ItemStack(Items.STICK, 8));
                inv.add(new net.minecraft.world.item.ItemStack(Items.CRAFTING_TABLE));
            }
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            server.tickRateManager().setTickRate(80);
        }
        if (ticks == 15) command.accept("mode Hades civilization");
        if (Boolean.getBoolean("olympus.test.caveRoute")) {
            check(ticks < 520, "Failed to visit the exposed northern vein");
            if (inv.countItem(Items.DIAMOND) == 0) return false;
            check(p.getBlockZ() <= start.getZ() - 4 && inv.countItem(Items.COBBLESTONE) == 0,
                    "Miner dug a tunnel instead of following a visible cave");
            LoggerFactory.getLogger("olympus-test").info("CAVE verified ticks={} steps={} diamond={} stone=0", ticks,
                    start.getZ() - p.getBlockZ(), inv.countItem(Items.DIAMOND));
            return true;
        }
        timber |= inv.countItem(Items.OAK_LOG) > 0;
        wooden |= inv.countItem(Items.WOODEN_PICKAXE) > 0;
        stone |= inv.countItem(Items.STONE_PICKAXE) > 0;
        raw |= inv.countItem(Items.RAW_IRON) >= 3;
        ingot |= inv.countItem(Items.IRON_INGOT) >= 3;
        iron |= inv.countItem(Items.IRON_PICKAXE) > 0;
        if (ticks % 300 == 0 || found == 0 && inv.countItem(Items.DIAMOND) > 0)
            LoggerFactory.getLogger("olympus-test").info("MINE tick={} offset={} pack={}", ticks,
                    p.blockPosition().subtract(start).toShortString(), inv.getNonEquipmentItems().stream()
                            .filter(s -> !s.isEmpty()).map(Object::toString).toList());
        if (inv.countItem(Items.DIAMOND) == 0) return false;
        check(timber && wooden && stone && raw && ingot && iron, "Skipped a mining prerequisite");
        if (found == 0) {
            check(p.getHealth() > 6 && p.getBlockY() < start.getY(), "Expected a safe descent");
            found = ticks;
        }
        return p.onGround() && p.getHealth() > 6 && p.getBlockY() == start.getY() && p.getBlockX() < start.getX() + 4;
    }
}
