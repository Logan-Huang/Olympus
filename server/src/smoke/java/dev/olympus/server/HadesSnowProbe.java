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

/** Rebuild the last few northbound treads, leaving the generated snow shelf untouched. */
final class HadesSnowProbe {
    private static final BlockPos START = new BlockPos(230, 141, -20);
    private static final BlockPos HOME = new BlockPos(7, 104, -21);
    private static final int ROCK = 29 * 64;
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
            for (int i = 0; i < 6; i++) {
                var at = START.below(i).south(i);
                for (int j = 0; j < 3; j++) level.setBlockAndUpdate(at.above(j), Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pack = p.getInventory();
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 261);
            pack.setItem(0, pick);
            pack.setItem(1, new ItemStack(Items.IRON_PICKAXE));
            pack.setItem(2, new ItemStack(Items.STONE_PICKAXE));
            pack.setItem(3, new ItemStack(Items.CRAFTING_TABLE));
            pack.setItem(4, new ItemStack(Items.DIAMOND, 3));
            pack.setItem(5, new ItemStack(Items.OAK_PLANKS, 12));
            pack.setItem(6, new ItemStack(Items.RAW_IRON, 3));
            for (int slot = 7; slot < 36; slot++) pack.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.setHealth(9);
            p.getFoodData().setFoodLevel(16);
        }
        if (ticks < 20) return false;
        if (!p.isAlive() || p.getHealth() < 9 || !p.getOffhandItem().is(Items.SHIELD)
                || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS)
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS))
            throw new AssertionError("Lost equipment or health at " + p.position());
        if (job == null) {
            Olympus.LOG.info("SNOW_START at={} {}", p.blockPosition(), CaveAscent.landingView(p));
            if (!p.level().getBlockState(START.above(3)).is(Blocks.SNOW_BLOCK))
                throw new AssertionError("Missing generated snow cap");
            job = new LoadedReturn(StockProbe.tasks(), HOME);
        }
        var result = Solo.tick(job, p);
        if (ticks % 100 == 0) Olympus.LOG.info("SNOW_STEP tick={} at={} {}", ticks, p.position(), job.detail());
        if (p.getBlockX() <= START.getX() - 12 && p.onGround() && p.level().canSeeSky(p.blockPosition())) {
            job.stop(p);
            int used = ROCK - p.getInventory().countItem(Items.COBBLESTONE);
            if (p.getInventory().countItem(Items.DIAMOND) != 3 || used < 1 || used > 8)
                throw new AssertionError("Lost ore or missed the paid ascent");
            Olympus.LOG.info("SNOW_RETURN at={} ticks={} used={}", p.blockPosition(), ticks, used);
            return true;
        }
        if (ticks > 1900 || result != Skill.Outcome.RUNNING) {
            var view = new NavigationTerrain(p, true);
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var pos = p.blockPosition().relative(side);
                Olympus.LOG.info("SNOW_EDGE {} {} {}", side, view.at(new NavigationRoute.Cell(pos.getX(), pos.getZ())),
                        Sight.sees(p, pos) ? p.level().getBlockState(pos) : "occluded");
            }
            throw new AssertionError("Failed landing at " + p.position() + " " + job.detail());
        }
        return false;
    }
}
