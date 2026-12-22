package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** A healthy miner is boxed into a short stone tread without a saved trail.
 * Real paid storage, followed by actual uphill work through a new rock type. */
final class ExitBayProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private int ticks;
    private Tasks.Completion result;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        int slots = switch (System.getProperty("olympus.test.mineBay")) {
            case "exitOne" -> 1;
            case "exitTwo" -> 2;
            default -> 0;
        };
        var start = new BlockPos(48, slots == 0 ? 68 : 11, 0);
        var bag = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(160);
            for (var at : BlockPos.betweenClosed(start.offset(-5, -1, -3), start.offset(14, 14, 3))) {
                boolean tread = at.getX() <= start.getX() && at.getZ() == start.getZ()
                        && at.getY() >= start.getY() && at.getY() <= start.getY()+1;
                level.setBlock(at, (tread ? Blocks.AIR : Blocks.STONE).defaultBlockState(), 2);
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            bag.setItem(0, new ItemStack(Items.CRAFTING_TABLE));
            bag.setItem(1, new ItemStack(Items.OAK_PLANKS, 15));
            bag.setItem(2, new ItemStack(Items.DIAMOND_PICKAXE));
            bag.setItem(3, new ItemStack(Items.DIAMOND, 3));
            bag.setItem(4, new ItemStack(Items.STICK, 2));
            for (int i = 5; i < 36 - slots; i++)
                bag.setItem(i, new ItemStack(i < 25 ? Items.COBBLED_DEEPSLATE : Items.GRAVEL, 64));
        }
        if (ticks == 10) {
            if (MineCache.exit(tasks, p, Direction.EAST) == null) throw new AssertionError("Missing exit cache");
            var escape = CaveAscent.haul(p, tasks, start.east(36).above(30));
            if (escape == null) throw new AssertionError("No witnessed haul");
            tasks.start(miner, p, UUID.randomUUID(), escape, end -> result = end);
        }
        if (result == null && ticks < 3000) return false;
        if (result == null || !result.status().equals("succeeded") || tasks.storage().entries().size() != 1)
            throw new AssertionError("Failed climb " + result + " at " + p.position() + " " + StorageLedger.totals(MenuActions.inventory(p)));
        var entry = tasks.storage().entries().getFirst();
        var box = new BlockPos(entry.at().x(),entry.at().y(),entry.at().z());
        if (!entry.crew() || !tasks.storage().fresh(entry) || !level.getBlockState(box).is(Blocks.CHEST)
                || !box.equals(start.north()) && !box.equals(start.south())
                || entry.credited().getOrDefault("cobbled_deepslate", 0) != 19 * 64
                || bag.countItem(Items.COBBLED_DEEPSLATE) != 64 || bag.countItem(Items.CRAFTING_TABLE) != 1
                || bag.countItem(Items.DIAMOND_PICKAXE) != 1 || bag.countItem(Items.DIAMOND) != 3
                || bag.countItem(Items.GRAVEL) != (11 - slots) * 64 || bag.countItem(Items.COBBLESTONE) < 4
                || bag.countItem(Items.OAK_PLANKS) != 7 || !p.getOffhandItem().is(Items.SHIELD)
                || p.getBlockY() < start.getY() + 3 || bag.getFreeSlot() < 0)
            throw new AssertionError("Bad storage exit " + entry + " at " + p.position() + " " + StorageLedger.totals(MenuActions.inventory(p)));
        System.out.println("EXIT CACHE verified free=" + slots + " ticks=" + ticks + " y=" + p.getBlockY());
        return true;
    }
}
