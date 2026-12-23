package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Test-only. A miner at Y69 has a full pack and no room for a new kind of stone. */
final class PackedExitProbe {
    private static final BlockPos START = new BlockPos(11, 69, 99);
    private final boolean merge = "merge".equals(System.getProperty("olympus.test.mineBay"));
    private final Agent miner = new Agent("Hades", "Hades");
    private int ticks;
    private CaveAscent climb;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(200);
            level.getChunkAt(START);
            for (var b : BlockPos.betweenClosed(START.offset(-6, -1, -6), START.offset(6, 3, 6))) {
                boolean open = b.equals(START) || b.equals(START.above());
                level.setBlock(b, (open ? Blocks.AIR : Blocks.STONE).defaultBlockState(), 2);
            }
            p.snapTo(Vec3.atBottomCenterOf(START), 0, 0);
            p.connection.resetPosition();
            if (!inv.isEmpty()) throw new AssertionError("Unexpected supplies");
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 22);
            inv.setItem(0, pick);
            inv.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(2, new ItemStack(Items.DIAMOND, 2));
            inv.setItem(3, new ItemStack(Items.OAK_PLANKS, 2));
            inv.setItem(4, new ItemStack(Items.STICK));
            p.getFoodData().setFoodLevel(merge ? 11 : 0);
            p.getFoodData().setSaturation(0);
            for (int i = 5; i < 36; i++) inv.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE,
                    merge && i == 5 ? 48 : merge && i == 6 ? 16 : 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        if (ticks < 10) return false;
        if (climb == null) {
            if (inv.getFreeSlot() >= 0) throw new AssertionError("Expected a full pack");
            climb = CaveAscent.rescue(p, StockProbe.tasks(), 0);
            if (climb == null) throw new AssertionError("No rescue from enclosed shaft");
        }
        var result = Solo.tick(climb, p);
        if (!p.getOffhandItem().is(Items.SHIELD) || result == Skill.Outcome.FAILED || ticks > 600)
            throw new AssertionError("Packed ascent " + climb.detail() + " at " + p.position());
        if (result != Skill.Outcome.SUCCESS) return false;
        climb.stop(p);
        if (p.getBlockY() < START.getY() + 2 || inv.countItem(Items.COBBLESTONE) == 0
                || inv.countItem(Items.DIAMOND) != 2 || inv.countItem(Items.CRAFTING_TABLE) != 1
                || inv.countItem(Items.COBBLED_DEEPSLATE) != (merge ? 30 : 31) * 64
                || inv.countItem(Items.STICK) != (merge ? 1 : 5) || inv.countItem(Items.OAK_PLANKS) != (merge ? 2 : 0)
                || !MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu)
            throw new AssertionError("Lost stock or did not climb " + p.position() + " " + MenuActions.inventory(p));
        Olympus.LOG.info("PACKED_EXIT merge={} ticks={} height={} sticks={} newRock={} gems=2 shield=true food={}", merge,
                ticks, p.getBlockY(), inv.countItem(Items.STICK), inv.countItem(Items.COBBLESTONE), p.getFoodData().getFoodLevel());
        return true;
    }
}
