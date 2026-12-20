package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/** Isolated Nether workshop and a concealed four-block seam behind a netherrack face. */
public final class NetherProbe {
    private static final BlockPos BASE = new BlockPos(5, 15, 6);
    private int ticks;
    private int maxDepth;
    private int debris;
    private int scrap;
    private int finished;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || !p.isAlive() || ++ticks > 3500) throw new AssertionError("Nether mining stalled");
        var inv = p.getInventory();
        if (ticks == 1) {
            server.tickRateManager().setTickRate(75);
            var nether = server.getLevel(Level.NETHER);
            if (nether == null) throw new AssertionError("No Nether");
            nether.getChunk(0, 0);
            for (int x = -2; x <= 9; x++) for (int y = -1; y <= 3; y++) for (int z = -3; z <= 3; z++) {
                var block = y < 0 || y == 3 || Math.abs(z) == 3 || x == -2 ? Blocks.BLACKSTONE
                        : x < 1 ? Blocks.AIR
                        : (x == 5 || x == 6) && (y == 0 || y == 1) && z == 0
                            ? Blocks.ANCIENT_DEBRIS : Blocks.NETHERRACK;
                nether.setBlockAndUpdate(BASE.offset(x, y, z), block.defaultBlockState());
            }
            nether.setBlockAndUpdate(BASE.south(), Blocks.CRAFTING_TABLE.defaultBlockState());
            nether.setBlockAndUpdate(BASE.north(), Blocks.FURNACE.defaultBlockState());
            if (!p.teleportTo(nether, BASE.getX() + 0.5, BASE.getY(), BASE.getZ() + 0.5, Set.of(), -90, 0, true))
                throw new AssertionError("Nether fixture entry failed");
            p.connection.resetPosition();
            inv.add(new ItemStack(Items.DIAMOND_PICKAXE));
            inv.add(new ItemStack(Items.GOLD_INGOT, 4));
            inv.add(new ItemStack(Items.COAL));
            return false;
        }
        if (ticks == 30) command.accept("work Hades netherite");
        maxDepth = Math.max(maxDepth, p.getBlockX() - BASE.getX());
        debris = Math.max(debris, inv.countItem(Items.ANCIENT_DEBRIS));
        scrap = Math.max(scrap, inv.countItem(Items.NETHERITE_SCRAP));
        if (ticks % 300 == 0) LoggerFactory.getLogger("olympus-test").info("NETHER ticks={} at={} debris={} scrap={}",
                ticks, p.blockPosition(), debris, scrap);
        if (inv.countItem(Items.NETHERITE_INGOT) == 0) return false;
        if (finished == 0) {
            if (p.level().dimension() != Level.NETHER || p.blockPosition().distSqr(BASE) > 1
                    || maxDepth < 4 || debris != 4 || scrap != 4 || inv.countItem(Items.GOLD_INGOT) != 0
                    || inv.countItem(Items.NETHERITE_SCRAP) != 0 || inv.countItem(Items.NETHERRACK) < 8)
                throw new AssertionError("Nether resources or return unconfirmed");
            finished = ticks;
            LoggerFactory.getLogger("olympus-test").info("NETHER depth={} debris={} scrap={} ingot=1 returned=true tick={}",
                    maxDepth, debris, scrap, ticks);
        }
        return ticks > finished + 5;
    }
}
