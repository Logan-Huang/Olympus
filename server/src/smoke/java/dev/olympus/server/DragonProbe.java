package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.function.Consumer;

/** Phase 200 only. A firing platform and towers in the End's empty outer ring. */
public final class DragonProbe {
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private int ticks, stopped;
    private Tasks tasks;
    private EndCrystal close, hidden, near, high, protectedNeighbor;
    private int initial;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        var end = server.getLevel(Level.END);
        check(p != null && p.isAlive() && end != null, "missing the worker or the End");
        if (Boolean.getBoolean("olympus.test.naturalCrystals")) return natural(p, end, command);
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(60);
            for (int x = 19; x < 25; x++) for (int z = -2; z < 4; z++) end.getChunk(x, z);
            for (var pos : BlockPos.betweenClosed(347, 59, -3, 353, 59, 3)) end.setBlockAndUpdate(pos, Blocks.END_STONE.defaultBlockState());
            close = tower(end, 350, 63, -9);
            hidden = tower(end, 319, 73, 0);
            near = tower(end, 380, 76, 0);
            high = tower(end, 350, 84, 35);
            protectedNeighbor = tower(end, 380, 80, 35);
            for (var pos : BlockPos.betweenClosed(330, 60, -4, 330, 90, 4)) end.setBlockAndUpdate(pos, Blocks.OBSIDIAN.defaultBlockState());
            check(p.teleportTo(end, 350.5, 60, 0.5, Set.of(), 0, 0, true), "fixture could not enter the End");
            p.connection.resetPosition();
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.BOW));
            p.getInventory().add(new ItemStack(Items.ARROW, 16));
            tasks = StockProbe.tasks();
            return false;
        }
        check(ticks < 600, "crystal test stalled " + tasks.report(ATLAS));
        if (ticks < 40) return false;
        if (ticks == 40) {
            command.accept("work Atlas end_crystals");
            check(tasks.busy(ATLAS), "crystal job refused");
            return false;
        }
        check(close.isAlive() && hidden.isAlive() && protectedNeighbor.isAlive(), "unsafe crystal destroyed");
        check(p.getHealth() == 20 && p.onGround() && Math.abs(p.getY() - 60) < 0.01, "injured or lost footing");
        int arrows = p.getInventory().countItem(Items.ARROW);
        if (stopped == 0) {
            check(tasks.busy(ATLAS), tasks.report(ATLAS));
            if (p.isUsingItem() && p.getTicksUsingItem() >= 12) {
                stopped = ticks;
                command.accept("stop Atlas");
            }
            return false;
        }
        if (ticks <= stopped + 25) {
            check(!tasks.busy(ATLAS) && !p.isUsingItem() && arrows == 16, "fired on stop");
            if (ticks == stopped + 25) {
                command.accept("resume Atlas");
                command.accept("work Atlas end_crystals");
                check(tasks.busy(ATLAS), "second job refused");
            }
            return false;
        }
        if (tasks.busy(ATLAS)) return false;
        LoggerFactory.getLogger("olympus-test").info("CRYSTALS ticks={} arrows={} report={} near={} high={} close={} hidden={} protected={} health={} stop={}",
                ticks, 16 - arrows, tasks.report(ATLAS), near.isAlive(), high.isAlive(), close.isAlive(), hidden.isAlive(),
                protectedNeighbor.isAlive(), p.getHealth(), stopped);
        check(!near.isAlive() && !high.isAlive() && arrows <= 14 && arrows >= 8, "visible targets or arrow debit");
        check(tasks.report(ATLAS).startsWith("succeeded 2 End crystals destroyed"), tasks.report(ATLAS));
        return true;
    }

    /** Generated main island and dragon. The fixture supplies a firing position and kit only. */
    private boolean natural(ServerPlayer p, ServerLevel end, Consumer<String> command) {
        if (++ticks == 1) {
            end.getServer().tickRateManager().setTickRate(60);
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) end.getChunk(x, z);
            var y = end.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 12, 6);
            check(p.teleportTo(end, 12.5, y, 6.5, Set.of(), 0, 0, true), "failed to enter the End");
            p.connection.resetPosition();
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.BOW));
            p.getInventory().add(new ItemStack(Items.ARROW, 32));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            tasks = StockProbe.tasks();
        }
        if (ticks < 40) return false;
        var area = new AABB(-64, 0, -64, 64, 140, 64);
        if (ticks == 40) {
            initial = end.getEntitiesOfClass(EndCrystal.class, area).size();
            check(initial == 10, "expected ten generated crystals, saw " + initial);
            command.accept("work Atlas end_crystals");
            check(tasks.busy(ATLAS), "crystal job refused");
            return false;
        }
        check(ticks < 1400, "natural pillar replay stalled " + tasks.report(ATLAS));
        if (tasks.busy(ATLAS)) return false;
        int arrows = 32 - p.getInventory().countItem(Items.ARROW);
        int cleared = initial - end.getEntitiesOfClass(EndCrystal.class, area).size();
        LoggerFactory.getLogger("olympus-test").info("DRAGON_NATURAL ticks={} arrows={} cleared={} health={} at={} report={}",
                ticks, arrows, cleared, p.getHealth(), p.position(), tasks.report(ATLAS));
        check(cleared >= 2 && arrows >= cleared && tasks.report(ATLAS).startsWith("succeeded " + cleared + " End crystals"), "natural crystals");
        return true;
    }

    private EndCrystal tower(ServerLevel end, int x, int y, int z) {
        for (var pos : BlockPos.betweenClosed(x - 1, 58, z - 1, x + 1, y - 2, z + 1)) end.setBlockAndUpdate(pos, Blocks.OBSIDIAN.defaultBlockState());
        end.setBlockAndUpdate(new BlockPos(x, y - 1, z), Blocks.BEDROCK.defaultBlockState());
        var crystal = new EndCrystal(end, x + 0.5, y, z + 0.5);
        check(end.addFreshEntity(crystal), "could not place target");
        return crystal;
    }

    private void check(boolean okay, String why) {
        if (!okay) throw new AssertionError(why);
    }
}
