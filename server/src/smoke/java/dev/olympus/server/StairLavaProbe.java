package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Isolated reproduction of the last witnessed turn on Poseidon's stair. */
final class StairLavaProbe {
    private static final BlockPos START = new BlockPos(325, -58, 260);
    private int ticks;
    private boolean invited, danger;
    private CaveAscent exit;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Poseidon");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Poseidon") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            var level = p.level();
            level.getChunkAt(START);
            for (var at : new BlockPos[]{START.south().below(), START, START.north().above()}) {
                for (int i = 0; i < 3; i++) {
                    var cell = at.above(i);
                    if (Excavate.stairRock(level.getBlockState(cell)))
                        level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                }
            }
            p.snapTo(Vec3.atBottomCenterOf(START.north().above()));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 10));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        }
        if (ticks < 15) return false;
        if (!p.isAlive() || p.getHealth() < 20 || p.isInLava() || p.isOnFire()
                || p.getInventory().countItem(Items.DIAMOND) != 10 || !p.getOffhandItem().is(Items.SHIELD))
            throw new AssertionError("Breach at " + p.position() + " HP " + p.getHealth());
        if (ticks == 15) {
            if (LavaWatch.visible(p, p.blockPosition(), 2) != null) throw new AssertionError("Already visible");
            exit = CaveAscent.rescue(p, StockProbe.tasks(), 3);
        }
        if (exit != null) {
            var result = Solo.tick(exit, p);
            if (!danger && LavaWatch.visible(p, p.blockPosition(), 2) != null) {
                danger = true;
                Olympus.LOG.info("STAIR_LAVA exposed={} at={}", ticks, p.blockPosition());
            }
            if (result != Skill.Outcome.RUNNING) {
                Olympus.LOG.info("STAIR_LAVA stop={} at={} detail={}", result, p.position(), exit.detail());
                exit.stop(p);
                exit = null;
            }
        }
        if (ticks < 400) return false;
        if (!danger || p.getStats().getValue(Stats.ITEM_USED, Items.COBBLED_DEEPSLATE) < 1
                || !p.level().getBlockState(new BlockPos(326,-55,259)).is(Blocks.COBBLED_DEEPSLATE)
                || !p.level().getBlockState(new BlockPos(325,-55,258)).is(Blocks.DEEPSLATE)
                || !p.level().getBlockState(new BlockPos(326,-55,258)).is(Blocks.LAVA))
            throw new AssertionError("No paid seal " + p.position());
        if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SCULK) != 0 || p.getBlockY() < -55)
            throw new AssertionError("Could not skirt the sculk at " + p.position());
        Olympus.LOG.info("STAIR_LAVA survived={} hp={}", p.position(), p.getHealth());
        return true;
    }
}
