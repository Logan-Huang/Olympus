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

/** A hungry miner with four free slots on a pair of previously raised dirt steps. */
final class HadesBankProbe {
    private static final BlockPos START = new BlockPos(-30, 94, -34);
    private static final BlockPos HOME = new BlockPos(-3, 104, -27);
    private boolean invited;
    private int ticks;
    private Skill job;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Hades") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            level.getChunkAt(START);
            for (int i = -6; i <= 1; i++) {
                var at = START.below(2).south(i).above(i);
                for (int j = 0; j < 3; j++) level.setBlockAndUpdate(at.above(j), Blocks.AIR.defaultBlockState());
                if (i >= 0) for (int j = 0; j < 2; j++) level.setBlockAndUpdate(at.above(j), Blocks.DIRT.defaultBlockState());
            }
            // The incident had a single visible lip at the lower dirt step.
            level.setBlockAndUpdate(START.east(), Blocks.AIR.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pack = p.getInventory();
            var stone = new ItemStack(Items.STONE_PICKAXE);
            stone.setDamageValue(stone.getMaxDamage() - 9);
            var iron = new ItemStack(Items.IRON_PICKAXE);
            iron.setDamageValue(iron.getMaxDamage() - 83);
            pack.setItem(0, stone);
            pack.setItem(1, iron);
            pack.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(3, new ItemStack(Items.STICK, 6));
            pack.setItem(4, new ItemStack(Items.RAW_IRON, 4));
            pack.setItem(5, new ItemStack(Items.DIRT, 16));
            for (int slot = 6; slot < 32; slot++) pack.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.setHealth(19.04f);
            p.getFoodData().setFoodLevel(3);
        }
        if (ticks < 20) return false;
        if (!p.isAlive() || p.getHealth() < 19 || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
            throw new AssertionError("Lost equipment or health at " + p.position());
        if (job == null) {
            Olympus.LOG.info("HADES_START at={} {}", p.blockPosition(), CaveAscent.landingView(p));
            job = new LoadedReturn(StockProbe.tasks(), HOME);
        }
        var result = Solo.tick(job, p);
        if (ticks % 100 == 0) Olympus.LOG.info("HADES_STEP tick={} at={} {}", ticks, p.position(), job.detail());
        if (result == Skill.Outcome.SUCCESS && p.blockPosition().distSqr(HOME) <= 9 * 9 && p.onGround()) {
            job.stop(p);
            if (p.getInventory().countItem(Items.RAW_IRON) != 4 || p.getInventory().countItem(Items.DIRT) >= 16)
                throw new AssertionError("Lost ore or missed the paid ascent");
            Olympus.LOG.info("HADES_RETURN at={} ticks={} dirtUsed={}", p.blockPosition(), ticks,
                    16 - p.getInventory().countItem(Items.DIRT));
            return true;
        }
        if (ticks > 3000 || result != Skill.Outcome.RUNNING)
            throw new AssertionError("Failed landing at " + p.position() + " " + job.detail());
        return false;
    }
}
