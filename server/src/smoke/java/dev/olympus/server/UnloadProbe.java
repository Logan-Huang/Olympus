package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Surface reproduction of miners reaching daylight with all 36 slots full,
 * a shield in hand, one table and too few boards to make the first chest. */
public final class UnloadProbe {
    private int ticks;
    private Tasks.Completion result;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var player = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (player == null || ticks == 0 && !player.onGround()) return false;
        var world = server.overworld();
        var start = new BlockPos(48, 82, 0);
        var stump = start.east(6);
        var bag = player.getInventory();
        var tasks = StockProbe.tasks();
        boolean mixed = "unloadMixed".equals(System.getProperty("olympus.test.ironRoute"));
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(120);
            for (var cell : BlockPos.betweenClosed(start.offset(-14,-1,-14), start.offset(14,-1,14)))
                world.setBlockAndUpdate(cell, Blocks.GRASS_BLOCK.defaultBlockState());
            for (int y = 0; y < 4; y++) world.setBlockAndUpdate(stump.above(y), Blocks.OAK_LOG.defaultBlockState());
            for (var cell : BlockPos.betweenClosed(stump.offset(-2, 2, -2), stump.offset(2, 4, 2)))
                if (world.getBlockState(cell).isAir()) world.setBlockAndUpdate(cell, Blocks.OAK_LEAVES.defaultBlockState());
            player.snapTo(Vec3.atBottomCenterOf(start));
            player.connection.resetPosition();
            player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            bag.setItem(0, new ItemStack(Items.CRAFTING_TABLE));
            bag.setItem(1, new ItemStack(mixed ? Items.BIRCH_PLANKS : Items.OAK_PLANKS, mixed ? 4 : 1));
            bag.setItem(2, new ItemStack(Items.DIAMOND_PICKAXE));
            bag.setItem(3, new ItemStack(Items.DIAMOND, 3));
            for (int slot = 4; slot < 36; slot++)
                bag.setItem(slot, new ItemStack(slot < 6 ? Items.COBBLESTONE : Items.GRAVEL, 64));
        }
        if (ticks == 8) {
            // No surplus rock. The full pack must be left alone, and a new
            // attempt with the same shortage must back off.
            var store = new MineStore();
            var agent = new Agent("Hades", "Hades");
            var trail = new MineTrail();
            var first = store.unload(agent, player, tasks, trail);
            if (first == null || first.tick(player) != Skill.Outcome.FAILED) throw new AssertionError("Unsafe drop");
            first.stop(player);
            if (bag.getFreeSlot() >= 0 || store.unload(agent, player, tasks, trail) != null)
                throw new AssertionError("Retry loop or lost cargo");
            for (int slot = 6; slot < 24; slot++) bag.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
        if (ticks == 10) {
            var agent = new Agent("Hades", "Hades");
            var unload = tasks.mineStore.unload(agent, player, tasks, new MineTrail());
            if (unload == null || bag.getFreeSlot() >= 0) throw new AssertionError("Missing full mine supply run");
            tasks.start(agent, player, UUID.randomUUID(), unload, end -> result = end);
        }
        if (result == null && ticks < 3500) return false;
        if (result == null || !result.status().equals("succeeded") || tasks.storage().entries().size() != 1)
            throw new AssertionError("Storage trip " + result + " at " + player.position());
        var receipt = tasks.storage().entries().stream().findFirst().orElseThrow();
        int credit = receipt.credited().getOrDefault("cobblestone", 0);
        int loose = world.getEntitiesOfClass(ItemEntity.class, new AABB(start).inflate(14)).stream()
                .filter(e -> e.getItem().is(Items.COBBLESTONE)).mapToInt(e -> e.getItem().getCount()).sum();
        int wood = bag.countItem(Items.OAK_LOG) * 4 + bag.countItem(Items.OAK_PLANKS) + bag.countItem(Items.BIRCH_PLANKS);
        if (credit != 19 * 64 || loose != 0 || bag.countItem(Items.COBBLESTONE) != 64 || !receipt.crew()
                || !tasks.storage().fresh(receipt) || bag.countItem(Items.CRAFTING_TABLE) != 1
                || bag.countItem(Items.DIAMOND_PICKAXE) != 1 || bag.countItem(Items.DIAMOND) != 3
                || bag.countItem(Items.GRAVEL) != 12 * 64 || !player.getOffhandItem().is(Items.SHIELD)
                || world.getBlockState(stump).is(Blocks.OAK_LOG) || wood != (mixed ? 12 : 9)
                || bag.getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count() < 10)
            throw new AssertionError("Unloading failed " + receipt + " loose=" + loose + " wood=" + wood
                    + " stump=" + world.getBlockState(stump) + " stock=" + StorageLedger.totals(MenuActions.inventory(player))
                    + " shield=" + player.getOffhandItem() + " fresh=" + tasks.storage().fresh(receipt));
        System.out.println("SURFACE SUPPLY verified tick=" + ticks + " credited=" + credit + " loose=" + loose);
        return true;
    }
}
