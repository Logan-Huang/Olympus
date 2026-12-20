package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Two independent donors and a hostile replacement at the identical coordinates. */
final class HomeChestProbe {
    static final boolean GUEST = Boolean.getBoolean("olympus.test.gallerySeven")
            && Boolean.getBoolean("olympus.test.sharedHome") && Boolean.getBoolean("olympus.test.guestChest");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena");
    private static final boolean PICKUP = Boolean.getBoolean("olympus.test.stonePickup");
    private static final List<Item> MATERIAL = List.of(Items.COBBLESTONE, Items.BIRCH_PLANKS, Items.DIRT);
    private final BlockPos door;
    private final BlockPos chest;
    private int ticks;
    private int visitor;
    private boolean entered;
    private boolean opened;
    private boolean started;
    private ChestBlockEntity original;
    private ChestBlockEntity guest;
    private int handoff;
    private final dev.olympus.server.StockProbe stock = new dev.olympus.server.StockProbe();

    HomeChestProbe(BlockPos door) {
        this.door = door;
        chest = locker(door);
    }

    static BlockPos locker(BlockPos door) {
        return GUEST ? door.south(4).east() : door.south(5).west();
    }

    static void verifyGuest(MinecraftServer server, BlockPos door, ChestBlockEntity expected) {
        var level = server.overworld();
        var pos = door.south(5).west();
        var state = level.getBlockState(pos);
        check(expected != null && level.getBlockEntity(pos) == expected && state.is(Blocks.CHEST)
                && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE, "Replaced or joined the resident's chest");
        check(expected.getItem(0).is(Items.DIAMOND) && expected.getItem(0).getCount() == 2,
                "Resident's diamonds moved");
        for (int slot = 1; slot < expected.getContainerSize(); slot++)
            check(expected.getItem(slot).isEmpty(), "Deposited into the resident's chest");
        for (var player : server.getPlayerList().getPlayers())
            check(!(player.containerMenu instanceof ChestMenu menu && menu.getContainer() == expected),
                    "Opened the resident's original chest");
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (handoff > 0) return stone(server, command);
        String who = CREW.get(visitor);
        var p = server.getPlayerList().getPlayerByName("AI." + who);
        var inv = p.getInventory();
        var level = p.level();
        check(++ticks < 1600, "No completed house storage visit by " + who);
        if (GUEST) {
            if (ticks == 1) guest = (ChestBlockEntity) level.getBlockEntity(door.south(5).west());
            verifyGuest(server, door, guest);
        }
        if (visitor == 2 && Boolean.getBoolean("olympus.test.stockRun"))
            return stock.tick(server, p, chest, door, original);
        if (!started) {
            command.accept("mode " + who + " manual");
            command.accept("combat " + who + " false");
            if (visitor == 0) original = (ChestBlockEntity) level.getBlockEntity(chest);
            if (visitor == 2) {
                check(original.countItem(Items.COBBLESTONE) == 8 && original.countItem(Items.BIRCH_PLANKS) == 8,
                        "Missing a previous contribution");
                // In this disposable server simulate a human replacing the chest with their own.
                original.clearContent();
                level.setBlockAndUpdate(chest, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
                var replacement = (ChestBlockEntity) level.getBlockEntity(chest);
                check(replacement != null && replacement != original, "Fixture did not replace the block entity");
                replacement.setItem(0, new ItemStack(Items.DIAMOND, 2));
            }
            inv.clearContent();
            inv.add(new ItemStack(MATERIAL.get(visitor), visitor == 1 ? 24 : 32));
            inv.add(new ItemStack(Items.WHEAT_SEEDS, 64));
            inv.add(new ItemStack(Items.IRON_AXE));
            command.accept("priority " + who + " balanced");
            command.accept("mode " + who + " civilization");
            started = true;
            return false;
        }
        if (ticks % 120 == 0) command.accept("inspect " + who);
        if (p.containerMenu instanceof ChestMenu menu) {
            check(visitor < 2 && menu.getContainer() == original, "Opened a resident's chest");
            if (GUEST) check(p.blockPosition().equals(door.south(4)), "Opened the new chest from the wrong aisle tile");
            opened = true;
        }
        entered |= p.blockPosition().equals(door.south(GUEST ? 4 : 5));
        if (!entered || level.getBlockState(door).getValue(DoorBlock.OPEN) || p.getBlockZ() >= door.getZ()) return false;
        check(inv.countItem(Items.WHEAT_SEEDS) == 64 && inv.countItem(Items.IRON_AXE) == 1, "Personal stock moved");
        check(inv.countItem(MATERIAL.get(visitor)) == (visitor == 0 ? 24 : visitor == 1 ? 16 : 32),
                "Unexpected reserve change by " + who);
        check(p.containerMenu == p.inventoryMenu && opened == (visitor < 2), "Wrong chest lifecycle");
        if (visitor == 2) {
            var replacement = (ChestBlockEntity) level.getBlockEntity(chest);
            check(replacement.countItem(Items.DIAMOND) == 2 && replacement.countItem(Items.DIRT) == 0,
                    "Resident's stock changed");
            if (GUEST) LoggerFactory.getLogger("olympus-test").info(
                    "GUEST_CHEST diamonds=2 untouched=true alternate={} stand={} replacementIgnored=true",
                    chest.toShortString(), door.south(4).toShortString());
            LoggerFactory.getLogger("olympus-test").info(
                    "HOME_CHEST ticks={} donors=2 stone=8 boards=8 seedsKept=64 toolsKept=true replacementIgnored=true", ticks);
            if (Boolean.getBoolean("olympus.test.stoneCrew") || PICKUP) {
                command.accept("mode Athena manual");
                command.accept("spawn Hades");
                handoff++;
                return false;
            }
            return true;
        }
        check(original.countItem(MATERIAL.get(visitor)) == 8, "Wrong shared stock count");
        command.accept("mode " + who + " manual");
        command.accept("remove " + who);
        visitor++;
        entered = opened = started = false;
        return false;
    }

    private boolean stocked;
    private int received;
    private int batch;
    private boolean stone(MinecraftServer server, Consumer<String> command) {
        check(++handoff < 500, "Full miner never shared supplies");
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        var helper = server.getPlayerList().getPlayerByName("AI.Athena");
        if (p == null || !p.onGround() || helper == null) return false;
        var pack = p.getInventory();
        var bag = helper.getInventory();
        if (!stocked) {
            stocked = true;
            p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(door.north(3).west(7)));
            p.connection.resetPosition();
            helper.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(door.north(3)));
            helper.connection.resetPosition();
            for (int i = 0; i < 36; i++) pack.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
            pack.setItem(0, new ItemStack(Items.DIAMOND, 2));
            check(bag.countItem(Items.COBBLESTONE) == 0, "Expected an unstocked helper");
            if (PICKUP) {
                p.getFoodData().setFoodLevel(8);
                p.getFoodData().setSaturation(0);
                bag.add(new ItemStack(Items.COBBLESTONE, 64));
            }
            command.accept("mode Hades civilization");
            command.accept("mode Athena civilization");
            return false;
        }
        check(pack.countItem(Items.DIAMOND) == 2 && bag.countItem(Items.WHEAT_SEEDS) == 64,
                "Personal items moved");
        check(((ChestBlockEntity) p.level().getBlockEntity(chest)).countItem(Items.DIAMOND) == 2,
                "Used the replaced chest");
        if (PICKUP) {
            check(p.blockPosition().equals(door.north(3).west(7)), "Hungry miner walked instead of waiting for pickup");
            if (batch > 0) return pack(p, command);
        }
        int stock = PICKUP ? 64 : 0;
        if (bag.countItem(Items.COBBLESTONE) == stock) return false;
        check(bag.countItem(Items.COBBLESTONE) == stock + 64 && pack.countItem(Items.COBBLESTONE) == 34 * 64
                && pack.getFreeSlot() >= 0, "Missing full stack handoff");
        // Let both live jobs observe the pickup before the fixture stops the server.
        if (++received < 4) return false;
        LoggerFactory.getLogger("olympus-test").info("STONE_CREW ticks={} shared=64 freeSlot=true reserve={} gems=2",
                handoff, pack.countItem(Items.COBBLESTONE));
        if (PICKUP) {
            command.accept("mode Athena manual");
            return pack(p, command);
        }
        return true;
    }

    // With nobody else on duty, reproduce the two real 36-slot packs' usable recipes.
    private boolean pack(net.minecraft.server.level.ServerPlayer miner, Consumer<String> command) {
        var inv = miner.getInventory();
        if (batch > 0) {
            if (inv.getFreeSlot() < 0 || miner.inventoryMenu.getInputGridSlots().stream().anyMatch(s -> s.hasItem()))
                return false;
            check(inv.countItem(Items.COBBLESTONE) == (batch == 3 ? 29 : 31) * 64 && inv.countItem(Items.CRAFTING_TABLE) == 1,
                    "Compacting touched the bench or stone");
            if (batch == 1) check(inv.countItem(Items.OAK_PLANKS) == 10 && inv.countItem(Items.STICK) == 2
                    && inv.countItem(Items.OAK_LOG) == 0, "Did not merge the milled oak");
            else if (batch == 2) check(inv.countItem(Items.STICK) == 16 && inv.countItem(Items.BIRCH_LOG) == 1
                    && inv.countItem(Items.OAK_PLANKS) == 0, "Did not retain working timber and make handles");
            else {
                check(inv.countItem(Items.TORCH) == 11 && inv.countItem(Items.COAL) == 11
                        && inv.countItem(Items.STICK) == 0 && inv.countItem(Items.BIRCH_LOG) == 1
                        && inv.countItem(Items.OAK_PLANKS) == 2, "Did not merge lighting supplies while keeping timber");
                LoggerFactory.getLogger("olympus-test").info(
                        "STONE_PICKUP hunger=8 stationary=true shared=64 oakBoards=10 sticks=16 torches=11 retainedBench=true freeSlot=true");
                return true;
            }
        }
        command.accept("mode Hades manual");
        ++batch;
        inv.setItem(0, new ItemStack(Items.DIAMOND, 2));
        inv.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
        inv.setItem(2, new ItemStack(batch == 1 ? Items.OAK_LOG : Items.BIRCH_LOG, batch == 1 ? 2 : 1));
        inv.setItem(3, new ItemStack(Items.OAK_PLANKS, batch == 2 ? 4 : 2));
        inv.setItem(4, new ItemStack(Items.STICK, batch == 2 ? 8 : 2));
        for (int i = 5; i < 36; i++) inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        if (batch == 3) {
            inv.setItem(5, new ItemStack(Items.COAL, 13));
            inv.setItem(6, new ItemStack(Items.TORCH, 3));
        }
        command.accept("mode Hades civilization");
        return false;
    }
}
