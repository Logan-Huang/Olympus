package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Lost trail before the first house, with a nearly full pack in a wide cave. */
final class ChestAscentProbe {
    private static final Agent MINER = new Agent("Hades", "Hades");
    private static final BlockPos START = new BlockPos(44, 33, 40);
    private static final BlockPos BOX = START.above(32).east(2);
    private int ticks;
    private boolean invited;

    boolean selected() { return "chestAscent".equals(System.getProperty("olympus.test.shaftReturn")); }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
        }
        if (!(server.getPlayerList().getPlayer(MINER.id()) instanceof EntityPlayerMPFake p)) return false;
        var storage = StockProbe.tasks().storage();
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            command.accept("mode Hades manual");
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -1; y < 48; y++) {
                boolean chamber = Math.abs(x) < 5 && Math.abs(z) < 5 && y >= 0 && y < 7;
                var block = chamber || y >= 32 ? Blocks.AIR : y == 31 ? Blocks.GRASS_BLOCK
                        : y >= 29 ? Blocks.DIRT : Blocks.STONE;
                level.setBlock(START.offset(x,y,z), block.defaultBlockState(), 2);
            }
            level.setBlock(BOX, Blocks.CHEST.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(START.above(32)), 0, 0);
            if (!storage.placed(p, BOX)) throw new AssertionError("Cannot register shared storage");
            p.snapTo(Vec3.atBottomCenterOf(START), 0, 0);
            p.connection.resetPosition();
            p.setHealth(8);
            p.getFoodData().setFoodLevel(12);
            inv.setItem(0, new ItemStack(Items.IRON_PICKAXE));
            inv.setItem(1, new ItemStack(Items.RAW_IRON));
            for (int i = 2; i < 34; i++) inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        }
        if (ticks == 20) {
            var roof = START.above(7);
            for (var danger : new net.minecraft.world.level.block.Block[]{Blocks.GRAVEL, Blocks.WATER, Blocks.CHEST}) {
                level.setBlock(roof, danger.defaultBlockState(), 2);
                if (ChestAscent.start(p, StockProbe.tasks().claims()) != null)
                    throw new AssertionError("Unsafe roof " + danger);
            }
            level.setBlock(roof, Blocks.STONE.defaultBlockState(), 2);
            if (ChestAscent.start(p, StockProbe.tasks().claims()) == null)
                throw new AssertionError("Expected a safe shaft");
            command.accept("mode Hades civilization");
        }
        if (ticks > 2800 || !p.isAlive()) throw new AssertionError("Stranded at " + p.blockPosition());
        if (ticks < 20 || !p.onGround() || p.getBlockY() < 65) return false;
        for (int y = 0; y < 32; y++)
            if (!level.getBlockState(START.above(y)).is(Blocks.COBBLESTONE))
                throw new AssertionError("Missing lift at " + y);
        var receipt = storage.remembered(p, BOX);
        if (receipt == null || receipt.credited().isEmpty() || p.containerMenu != p.inventoryMenu)
            return false;
        if (receipt.credited().getOrDefault("cobblestone",0) + inv.countItem(Items.COBBLESTONE) != 32*64-32+22
                || receipt.credited().getOrDefault("raw_iron",0) + inv.countItem(Items.RAW_IRON) != 1
                || inv.getNonEquipmentItems().stream().noneMatch(i -> i.is(Items.IRON_PICKAXE) && i.getDamageValue() >= 22))
            throw new AssertionError("Unexpected mining balance " + receipt.credited());
        Olympus.LOG.info("CHEST_ASCENT ticks={} y={} stored={}", ticks, p.getBlockY(), receipt.credited());
        return true;
    }
}
