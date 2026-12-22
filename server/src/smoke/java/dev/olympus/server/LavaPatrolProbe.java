package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Trial 12's generated lava fall. The hostile positions and shot are staged,
 * since the trial recorded the miner's last position but not each mob's. */
final class LavaPatrolProbe {
    private static final BlockPos DRY = new BlockPos(-5, 78, 105);
    private static final Agent SMITH = new Agent("Hephaestus", "Hephaestus");
    private int ticks, start;
    private Mob archer, zombie;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("spawn Hephaestus");
            return false;
        }
        if (!(server.getPlayerList().getPlayer(SMITH.id()) instanceof EntityPlayerMPFake p)) return false;
        var level = p.level();
        if (start == 0) {
            start = ticks;
            command.accept("mode Hephaestus manual");
            level.getChunkAt(DRY);
            p.snapTo(Vec3.atBottomCenterOf(DRY.west(2)));
            p.connection.resetPosition();
            return false;
        }
        int age = ticks - start;
        if (archer == null) {
            // Wait for the stream 24 blocks above to reach the natural bank.
            if (age < 1400 || !level.isPositionEntityTicking(DRY)) return false;
            if (!level.getBlockState(DRY.east()).is(Blocks.LAVA) || !level.getBlockState(DRY).isAir())
                throw new AssertionError("Different lava fall");
            level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                    .getOrThrow(WorldClocks.OVERWORLD), 18_000L);
            start = ticks;
            p.snapTo(Vec3.atBottomCenterOf(DRY).add(.12, 0, 0), 90, 0);
            p.connection.resetPosition();
            p.setHealth(1.55f);
            p.getFoodData().setFoodLevel(15);
            p.getFoodData().setSaturation(0);
            p.getInventory().add(new ItemStack(Items.STONE_SWORD));
            p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            archer = EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
            archer.setNoAi(true);
            archer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            archer.snapTo(Vec3.atBottomCenterOf(DRY.west(6).north(3)));
            if (!level.addFreshEntity(archer) || !p.hasLineOfSight(archer)) throw new AssertionError("No shooter");
            zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
            zombie.setHealth(7);
            zombie.snapTo(Vec3.atBottomCenterOf(DRY.west(3)));
            zombie.setTarget(p);
            if (!level.addFreshEntity(zombie)) throw new AssertionError("No zombie");
            command.accept("combat Hephaestus true");
            return false;
        }
        if (age == 8) {
            var arrow = new Arrow(level, archer, new ItemStack(Items.ARROW), archer.getMainHandItem());
            var delta = p.getEyePosition().subtract(arrow.position());
            arrow.shoot(delta.x, delta.y, delta.z, 1.95f, 0);
            if (!level.addFreshEntity(arrow)) throw new AssertionError("No shot");
        }
        if (p.isInLava() || p.isOnFire() || !p.isAlive() || p.getHealth() < 1.54f || age > 250)
            throw new AssertionError("Loss " + p.position() + " hp=" + p.getHealth() + " age=" + age);
        int blocked = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD);
        if (age == 17 && (blocked == 0 || !p.blockPosition().equals(DRY)))
            throw new AssertionError("Did not guard the dry bank during the shot");
        if (age < 50 || zombie.isAlive() || archer.isAlive()) return false;
        if (archer.getLastHurtByMob() != p || p.getArmorValue() != 20 || !p.getOffhandItem().is(Items.SHIELD)
                || p.getInventory().countItem(Items.STONE_PICKAXE) != 1)
            throw new AssertionError("Expected a defeated archer and intact mining kit");
        Olympus.LOG.info("LAVA_CLEAR t={} hp={} blocked={} armor={}", age, p.getHealth(), blocked, p.getArmorValue());
        return true;
    }
}
