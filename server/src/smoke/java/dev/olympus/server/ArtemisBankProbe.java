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

/** A diamond miner with two free slots returning from a natural cave. */
final class ArtemisBankProbe {
    private static final BlockPos START = new BlockPos(-65, 60, -57);
    private static final BlockPos HOME = new BlockPos(-3, 104, -27);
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
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            level.getChunkAt(START);
            // Restore the previously built lift under the logged stance.
            for (int i = 1; i <= 3; i++) level.setBlockAndUpdate(START.below(i), Blocks.COBBLESTONE.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pack = p.getInventory();
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 1267);
            pack.setItem(0, pick);
            pack.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(2, new ItemStack(Items.OAK_PLANKS, 19));
            pack.setItem(3, new ItemStack(Items.STICK, 6));
            pack.setItem(4, new ItemStack(Items.COBBLESTONE, 22));
            for (int slot = 5; slot < 34; slot++) pack.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setHealth(6.6018705f);
            p.getFoodData().setFoodLevel(11);
        }
        if (ticks < 20) return false;
        if (!p.isAlive() || p.getHealth() < 6.6 || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS))
            throw new AssertionError("Lost equipment or health at " + p.position());
        if (job == null) {
            Olympus.LOG.info("BANK_START at={} {}", p.blockPosition(), CaveAscent.landingView(p));
            job = new LoadedReturn(StockProbe.tasks(), HOME);
        }
        var result = Solo.tick(job, p);
        if (ticks % 100 == 0) Olympus.LOG.info("BANK_STEP tick={} at={} {}", ticks, p.position(), job.detail());
        if (result == Skill.Outcome.SUCCESS && p.blockPosition().distSqr(HOME) <= 9 * 9 && p.onGround()) {
            if (!p.level().getBlockState(START).is(Blocks.COBBLESTONE))
                throw new AssertionError("Did not place a paid climbing support");
            job.stop(p);
            Olympus.LOG.info("BANK_RETURN at={} ticks={}", p.blockPosition(), ticks);
            return true;
        }
        if (ticks > 6000 || result != Skill.Outcome.RUNNING)
            throw new AssertionError("Failed landing at " + p.position() + " " + job.detail()
                    + " " + CaveAscent.landingView(p));
        return false;
    }
}
