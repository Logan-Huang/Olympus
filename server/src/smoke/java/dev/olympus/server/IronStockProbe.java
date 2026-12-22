package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** A credited supply chest funds a five-ingot request and a miner's first iron pick. */
public final class IronStockProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final Agent worker = new Agent("Hestia", "Hestia");
    private final MineTrail trail = new MineTrail();
    private final BlockPos chest = new BlockPos(20, 73, 2);
    private int ticks;
    private int stage;
    private boolean running;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var people = server.getPlayerList();
        var hades = (EntityPlayerMPFake) people.getPlayer(miner.id());
        if (hades == null || ticks == 0 && !hades.onGround()) return false;
        var level = server.overworld();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            command.accept("spawn Hestia");
            command.accept("mode Hestia manual");
            server.tickRateManager().setTickRate(120);
            for (var pos : BlockPos.betweenClosed(chest.offset(-4, -1, -4), chest.offset(4, -1, 4)))
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            level.setBlockAndUpdate(chest.west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            hades.snapTo(Vec3.atBottomCenterOf(chest.west()));
            hades.connection.resetPosition();
            hades.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 8));
            hades.getInventory().setItem(1, new ItemStack(Items.STICK, 2));
        }
        var hestia = (EntityPlayerMPFake) people.getPlayer(worker.id());
        if (hestia == null || running) return false;
        if (stage == 0) {
            hestia.snapTo(Vec3.atBottomCenterOf(chest.east(2)));
            hestia.connection.resetPosition();
            stage++;
            return false;
        }
        if (!hestia.onGround() || !hades.onGround()) return false;
        var tasks = StockProbe.tasks();
        Skill skill;
        if (stage == 1) {
            if (!tasks.storage().placed(hades, chest)) throw new AssertionError("Missing chest receipt");
            skill = new Transfer("iron_ingot", 8, true, chest, tasks.storage()).shared();
        } else if (stage == 2) {
            skill = new Procure(tasks, worker, "iron_ingot", 5, new MineTrail(), null);
        } else if (hades.getInventory().countItem(Items.IRON_PICKAXE) == 1) {
            if (hestia.getInventory().countItem(Items.IRON_INGOT) != 5 || trail.active()
                    || !((net.minecraft.world.Container) level.getBlockEntity(chest)).isEmpty())
                throw new AssertionError("Inconsistent use of shared iron");
            Olympus.LOG.info("IRON STOCK five ingots and one iron pick from eight deposits in {} ticks", ticks);
            return true;
        } else {
            skill = Civilization.plan(miner, hades, tasks, 0, 0, trail, false).action();
            if (stage > 6 || skill == null || skill instanceof Prospect) throw new AssertionError("Unnecessary mining");
        }
        running = true;
        tasks.start(stage == 2 ? worker : miner, stage == 2 ? hestia : hades, UUID.randomUUID(), skill, result -> {
            if (!result.status().equals("succeeded")) throw new AssertionError("Stock stage " + stage + " " + result);
            stage++;
            running = false;
        });
        return false;
    }
}
