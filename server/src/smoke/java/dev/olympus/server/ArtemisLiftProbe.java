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

/** A nearly spent pick, full pack and an uphill turn on the swarm seed. */
final class ArtemisLiftProbe {
    private static final BlockPos START = new BlockPos(77, 35, 21);
    private boolean invited;
    private int ticks;
    private Skill job;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Artemis");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Artemis") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            var level = p.level();
            level.getChunkAt(START);
            for (int i = -1; i <= 6; i++) {
                var at = START.west(i).below(i);
                for (int y = 0; y < 3; y++)
                    level.setBlockAndUpdate(at.above(y), Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pack = p.getInventory();
            var stone = new ItemStack(Items.STONE_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 61);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 25);
            pack.setItem(0, stone);
            pack.setItem(1, iron);
            pack.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(3, new ItemStack(Items.OAK_PLANKS, 10));
            pack.setItem(4, new ItemStack(Items.STICK, 5));
            pack.setItem(5, new ItemStack(Items.COBBLESTONE, 22));
            pack.setItem(6, new ItemStack(Items.RAW_IRON, 3));
            pack.setItem(7, new ItemStack(Items.COBBLESTONE, 64));
            for (int slot = 8; slot < 36; slot++) pack.setItem(slot, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        }
        if (ticks < 20) return false;
        if (!p.isAlive() || p.getHealth() < 19 || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
            throw new AssertionError("Lost equipment on the way up");
        if (job == null) {
            Olympus.LOG.info("HOP_START at={} {}", p.blockPosition(), CaveAscent.landingView(p));
            job = new LoadedReturn(StockProbe.tasks(), new BlockPos(17, 96, 78));
        }
        var result = Solo.tick(job, p);
        if (p.getBlockY() >= START.getY() + 6 && p.onGround()) {
            job.stop(p);
            Olympus.LOG.info("HOP_RETURN at={} ticks={}", p.blockPosition(), ticks);
            return true;
        }
        if (ticks > 1800 || result != Skill.Outcome.RUNNING)
            throw new AssertionError("Failed landing at " + p.position() + " " + job.detail());
        return false;
    }
}
