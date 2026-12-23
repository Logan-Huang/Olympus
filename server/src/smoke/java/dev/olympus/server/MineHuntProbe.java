package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A miner with an axe takes one cow out of a herd of four. The pair of pigs next to it, closer by, is left alone.
 * With {@code far} the herd is out of sight and only remembered: once where it no longer is, once where it stands.
 */
final class MineHuntProbe {
    private final Agent miner = new Agent("Hades", "Hades");
    private final BlockPos start = new BlockPos(12, 72, 12);
    private final List<Animal> cows = new ArrayList<>(), pigs = new ArrayList<>();
    private final boolean far;
    private Skill job;
    private boolean searched;
    private int ticks;

    MineHuntProbe(boolean far) { this.far = far; }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        if (p == null) return false;
        var tasks = StockProbe.tasks();
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(100);
            for (var cell : BlockPos.betweenClosed(start.offset(-6, -1, -6), start.offset(far ? 94 : 46, -1, 6)))
                level.setBlock(cell, Blocks.STONE.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            return false;
        }
        if (ticks > (far ? 4000 : 1500) || !p.isAlive()) throw new AssertionError("Hunt stalled at " + p.position());
        if (job == null && (!p.onGround() || ticks < 20)) return false;
        if (job == null && far) {
            job = searched ? remembered(p, tasks, level, 76) : wandered(p, tasks);
            return false;
        }
        if (job == null) {
            if (cows.isEmpty()) {
                for (int i = 0; i < 2; i++) pigs.add(add(level, EntityTypes.PIG, 8, i * 4 - 2));
                for (int i = 0; i < 2; i++) cows.add(add(level, EntityTypes.COW, 34, i * 4 - 2));
                return false;
            }
            var supplies = new Hunt.Supplies();
            if (supplies.choose(miner, p, tasks, tasks.settlement, true) != null) throw new AssertionError("Hunting without an axe");
            inv.add(new ItemStack(Items.STONE_AXE));
            if (new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, false) != null) throw new AssertionError("Hunting without permission to fight");
            if (new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true) != null) throw new AssertionError("Took one of the last two");
            for (int i = 0; i < 2; i++) cows.add(add(level, EntityTypes.COW, 36, i * 4 - 2));
            inv.setItem(20, new ItemStack(Items.COOKED_BEEF, 3));
            if (new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true) != null) throw new AssertionError("Hunting with three meals in the pack");
            inv.setItem(20, ItemStack.EMPTY);
            var choice = new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true);
            if (choice == null) throw new AssertionError("No hunt before the mine");
            job = choice.action();
            return false;
        }
        var result = Solo.tick(job, p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (far && !searched) {
            // It walked there, found nothing, and does not set out for the same report again.
            if (result != Skill.Outcome.SUCCESS || !job.detail().contains("moved on") || p.getX() < start.getX() + 14
                    || new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true) != null)
                throw new AssertionError("Search without a herd: " + job.detail() + " " + result + " at " + p.position());
            searched = true;
            job = null;
            return false;
        }
        long left = cows.stream().filter(Animal::isAlive).count();
        if (result != Skill.Outcome.SUCCESS || left != 3 || inv.countItem(Items.BEEF) == 0
                || pigs.stream().anyMatch(a -> a.getHealth() < a.getMaxHealth()))
            throw new AssertionError(job.detail() + " " + result + " cows=" + left + " pack=" + MenuActions.inventory(p));
        Olympus.LOG.info("MINE_HUNT_OK ticks={} beef={} cowsLeft=3 pigsUnharmed=2 at={}", ticks, inv.countItem(Items.BEEF),
                p.blockPosition().toShortString());
        return true;
    }

    private Skill wandered(EntityPlayerMPFake p, Tasks tasks) {
        p.getInventory().add(new ItemStack(Items.STONE_AXE));
        if (new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true) != null) throw new AssertionError("Hunting without a herd");
        tasks.claims().herds.remember("cow", start.getX() + 30, start.getY(), start.getZ(), 4, p.level().getGameTime());
        return walk(p, tasks);
    }

    private Skill remembered(EntityPlayerMPFake p, Tasks tasks, net.minecraft.server.level.ServerLevel level, int x) {
        for (int i = 0; i < 4; i++) cows.add(add(level, EntityTypes.COW, x + i % 2 * 2, i * 2 - 3));
        // The report is a few blocks off. What counts is what stands there in plain sight.
        tasks.claims().herds.remember("cow", start.getX() + x + 5, start.getY(), start.getZ() + 2, 4, p.level().getGameTime());
        return walk(p, tasks);
    }

    private Skill walk(EntityPlayerMPFake p, Tasks tasks) {
        var choice = new Hunt.Supplies().choose(miner, p, tasks, tasks.settlement, true);
        if (choice == null || !(choice.action() instanceof HerdWalk)) throw new AssertionError("No walk back to the herd " + choice);
        return choice.action();
    }

    private Animal add(net.minecraft.server.level.ServerLevel level, EntityType<? extends Animal> type, int x, int z) {
        var animal = type.create(level, EntitySpawnReason.EVENT);
        animal.setNoAi(true);
        animal.snapTo(Vec3.atBottomCenterOf(start.offset(x, 0, z)), 0, 0);
        if (!level.addFreshEntity(animal)) throw new AssertionError("No herd");
        return animal;
    }
}
