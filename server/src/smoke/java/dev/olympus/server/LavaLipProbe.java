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

/** One synthetic knockback impulse over a pond lip. All recovery uses ordinary survival inputs. */
final class LavaLipProbe {
    private static final BlockPos START = new BlockPos(-6, 79, 107);
    private int ticks, contacts;
    private boolean invited, over;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Orion");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Orion") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            var level = p.level();
            level.getChunkAt(START);
            for (var pos : BlockPos.betweenClosed(START.offset(-4,-2,-3), START.offset(6,4,3))) {
                var state = pos.getY() >= START.getY() ? Blocks.AIR :
                        pos.getY() == START.getY() - 1 && pos.getX() > START.getX() && pos.getX() < START.getX() + 6
                                && Math.abs(pos.getZ()-START.getZ()) < 3 ? Blocks.LAVA : Blocks.STONE;
                level.setBlockAndUpdate(pos, state.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            p.setHealth(9.2f);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            p.getInventory().setItem(1, new ItemStack(Items.DIAMOND));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        }
        if (ticks == 20) p.setDeltaMovement(new Vec3(0.37, 0.24, 0));
        if (p.isInLava()) contacts++;
        if (p.getBlockX() > START.getX() && !p.onGround()) over = true;
        if (!p.isAlive() || contacts > 0 || p.isOnFire() || p.getHealth() < 9.2f
                || p.getInventory().countItem(Items.DIAMOND) != 1 || !p.getOffhandItem().is(Items.SHIELD))
            throw new AssertionError("Failed to catch the lip at " + p.position() + " lava ticks=" + contacts);
        if (ticks < 400) return false;
        if (!over || !p.onGround() || !p.blockPosition().equals(START) || p.isShiftKeyDown())
            throw new AssertionError("Did not return to the dry bank and release crouch");
        Olympus.LOG.info("LAVA_LIP escaped={} hp={} contacts={}", p.position(), p.getHealth(), contacts);
        return true;
    }
}
