package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.function.Consumer;

/** Reproduce the nine-tread turnaround with six remaining stone cuts. */
public final class RenewPickProbe {
    private final MineTrail trail = new MineTrail();
    private final BlockPos start = new BlockPos(48, 11, 0);
    private int ticks;
    private Skill job;
    private boolean spent;
    private boolean replaced;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = server.overworld();
        var inv = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(120);
            for (var pos : BlockPos.betweenClosed(start.offset(-10, -13, -11), start.offset(11, 2, 11))) {
                boolean open = pos.getX() <= start.getX() && pos.getZ() == 0 && pos.getY() >= 11 && pos.getY() <= 12;
                level.setBlockAndUpdate(pos, (open ? Blocks.AIR : Blocks.STONE).defaultBlockState());
            }
            for (int i = 8; i >= 0; i--) trail.record(start.west(i));
            trail.miningOre(true);
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            var rock = new ItemStack(Items.STONE_PICKAXE);
            rock.setDamageValue(rock.getMaxDamage() - 6);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 94);
            inv.setItem(0, iron);
            inv.setItem(1, rock);
            inv.setItem(2, new ItemStack(Items.OAK_PLANKS, 25));
            inv.setItem(3, new ItemStack(Items.STICK, 6));
            inv.setItem(4, new ItemStack(Items.COBBLESTONE, 12));
            inv.setItem(5, new ItemStack(Items.CRAFTING_TABLE));
        }
        if (ticks < 8) return false;
        if (job == null) job = Civilization.plan(new Agent("Hades", "Hades"), p,
                StockProbe.tasks(), 0, 0, trail, false).action();
        if (job == null || trail.returning() || ticks > 1800 || inv.countItem(Items.STONE_PICKAXE) > 1)
            throw new AssertionError("Renewal stalled at " + p.position() + " " + (job == null ? "idle" : job.detail()));
        var result = job.tick(p);
        spent |= inv.countItem(Items.STONE_PICKAXE) == 0;
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError(job.detail() + " at " + p.position()
                + " drops=" + level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                p.getBoundingBox().inflate(6)).stream().map(i -> i.getItem() + " " + i.position()).toList());
        job = null;
        var reserve = FieldKit.reserve(p, trail);
        if (!spent || reserve.stoneCuts() == 0) return false;
        if (reserve.gemCuts() != 94 || !replaced && reserve.stoneCuts() != 131 || inv.countItem(Items.STICK) != 4
                || !reserve.bench() || !reserve.canWorkBranch())
            throw new AssertionError("Invalid reserve " + reserve + " at " + p.position());
        replaced = true;
        if (p.getBlockY() >= 9 || reserve.stoneCuts() == 131) return false;
        Olympus.LOG.info("RENEWED tick={} reserve={} feet={}", ticks, reserve, p.blockPosition());
        return true;
    }
}
