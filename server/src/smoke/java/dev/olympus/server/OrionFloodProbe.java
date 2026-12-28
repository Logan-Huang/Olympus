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

import java.util.function.Consumer;

/** A reconstructed low ceiling and a second stream above the recorded seal. */
final class OrionFloodProbe {
    private static final BlockPos START = new BlockPos(86, -55, -77);
    private final EmergencyExit exit = new EmergencyExit();
    private int ticks, wet, dry, working;
    private boolean invited, poured, pinned, landed;
    private Tasks tasks;
    private Skill job;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Orion");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Orion") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            level.getChunkAt(START);
            level.getChunkAt(START.north(8));
            for (int height = 0; height <= 2; height++)
                level.setBlockAndUpdate(START.above(height), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(START.north().above(), Blocks.COBBLED_DEEPSLATE.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 1344);
            var pack = p.getInventory();
            pack.setItem(0, pick);
            pack.setItem(1, new ItemStack(Items.STONE_PICKAXE));
            pack.setItem(2, new ItemStack(Items.IRON_PICKAXE));
            pack.setItem(3, new ItemStack(Items.DIAMOND, 2));
            pack.setItem(4, new ItemStack(Items.OAK_PLANKS, 2));
            pack.setItem(5, new ItemStack(Items.STICK, 2));
            pack.setItem(6, new ItemStack(Items.CRAFTING_TABLE));
            for (int slot = 7; slot < 30; slot++) pack.setItem(slot, new ItemStack(Items.COBBLED_DEEPSLATE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.getFoodData().setFoodLevel(19);
            tasks = StockProbe.tasks();
        }
        // The log records the lower seal, not the origin of the residual water. Supply the stream as soon as the chunks
        // are ticking and let it reach Orion before the work begins. Nobody climbs out of the dry pit meanwhile.
        if (wet == 0) HoleWatch.clear();
        if (!poured) {
            if (ticks > 2400) throw new AssertionError("Flood chunks did not start ticking");
            poured = ticks > 1 && p.level().isPositionEntityTicking(START.north()) && p.level().isPositionEntityTicking(START);
            if (!poured) return false;
            p.level().setBlockAndUpdate(START.north().above(2), Blocks.WATER.defaultBlockState());
            Olympus.LOG.info("ORION_FLOOD tick={}", ticks);
            return false;
        }
        if (wet == 0 && !p.isInWater()) {
            if (++dry > 200) throw new AssertionError("The stream did not reach Orion");
            return false;
        }
        if (!p.isAlive() || p.getHealth() < 20 || p.isInLava() || p.isOnFire()
                || p.getInventory().countItem(Items.DIAMOND) != 2 || !p.getOffhandItem().is(Items.SHIELD) || dry + wet > 0 && ++working > 1400)
            throw new AssertionError("Stranded at " + p.position() + " HP " + p.getHealth() + " wet=" + wet);
        if (p.isInWater()) {
            wet++;
            if (wet > 80 && p.blockPosition().equals(START.above())) pinned = true;
            if (job != null) {
                job.stop(p);
                job = null;
            }
            exit.escape(p, true, tasks.claims(), tasks.claims());
            return false;
        }
        if (wet > 0 && exit.landing(p)) return false;
        exit.remember(p, ticks);
        if (job == null && !p.onGround()) return false;
        if (p.onGround() && wet > 0 && !landed) {
            landed = true;
            Olympus.LOG.info("ORION_LANDING tick={} pos={} wet={}", ticks, p.position(), wet);
        }
        if (p.onGround() && p.getBlockY() >= -49) {
            if (job != null) job.stop(p);
            if (!pinned || !landed || !p.level().getBlockState(START.north().above()).is(Blocks.COBBLED_DEEPSLATE)
                    || !p.level().getBlockState(START.north().above(2)).is(Blocks.WATER)
                    || !p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                    || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                    || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                    || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
                throw new AssertionError("Lost seal or equipment, or failed to reproduce flooded step");
            Olympus.LOG.info("ORION_DRY tick={} pos={} wet={}", ticks, p.position(), wet);
            return true;
        }
        if (job == null) job = CaveAscent.rescue(p, tasks, Direction.EAST.get2DDataValue(), true);
        if (job == null || Solo.tick(job, p) != Skill.Outcome.RUNNING)
            throw new AssertionError("Lost ascent at " + p.position() + " " + (job == null ? "-" : job.detail()));
        return false;
    }
}
