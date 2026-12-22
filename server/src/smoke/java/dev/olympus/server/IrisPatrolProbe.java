package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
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

/** Disposable stair and bank replays. Hold the shooter on the same
 * bearing and use actual arrows, with all movement and hits in survival. */
final class IrisPatrolProbe {
    private final boolean bank = "orionArcher".equals(System.getProperty("olympus.test.shaftReturn"));
    private final BlockPos start = bank ? new BlockPos(16, 89, 125) : new BlockPos(16, 91, 79);
    private final Agent agent = bank ? new Agent("Orion", "Orion") : new Agent("Iris", "Iris");
    private int ticks, started, shots;
    private Mob foe;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            command.accept("spawn " + agent.alias());
            return false;
        }
        if (!(server.getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p)) return false;
        var level = p.level();
        if (started == 0) {
            started = ticks;
            command.accept("mode " + agent.alias() + " manual");
            level.getChunkAt(start);
            if (!bank) for (int step = -5; step <= 5; step++) {
                var foot = step < 0 ? start.north(-step).below(-step) : start.west(step).above(Math.min(3, step));
                for (int h = 0; h < 3; h++) level.setBlockAndUpdate(foot.above(h), Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.setHealth(bank ? 20 : 18.03f);
            p.getFoodData().setFoodLevel(bank ? 15 : 17);
            p.getFoodData().setSaturation(0);
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - (bank ? 333 : 3));
            p.getInventory().add(pick);
            p.getInventory().add(new ItemStack(Items.STONE_SWORD));
            if (bank) p.getInventory().add(new ItemStack(Items.COBBLESTONE, 4));
            if (!bank) p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
            if (!bank) p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            else p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            return false;
        }
        int elapsed = ticks - started;
        if (foe == null) {
            var top = bank ? start.south(6).below(2) : start.west(3).above(3);
            if (elapsed > 400) throw new AssertionError("No ticking stair");
            if (elapsed < 25 || !level.isPositionEntityTicking(top)) return false;
            started = ticks;
            command.accept("combat " + agent.alias() + " true");
            var mob = (bank ? EntityTypes.SKELETON : EntityTypes.PILLAGER).create(level, EntitySpawnReason.EVENT);
            if (mob == null) throw new AssertionError("Missing archer");
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(bank ? Items.BOW : Items.CROSSBOW));
            mob.setNoAi(true);
            mob.snapTo(Vec3.atBottomCenterOf(top));
            if (!level.addFreshEntity(mob) || !p.hasLineOfSight(mob)) throw new AssertionError("No sight " + p.position());
            foe = mob;
            return false;
        }
        if (foe.isAlive() && elapsed % 55 == 8 && foe.hasLineOfSight(p)) {
            var arrow = new Arrow(level, foe, new ItemStack(Items.ARROW), foe.getMainHandItem());
            var delta = p.getEyePosition().subtract(arrow.position());
            arrow.shoot(delta.x, delta.y, delta.z, 2.4f, 0);
            if (!level.addFreshEntity(arrow)) throw new AssertionError("Missing shot");
            shots++;
        }
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire() || p.getHealth() < (bank ? 20 : 14)
                || elapsed > 320 || p.getBlockY() < (bank ? 86 : 91))
            throw new AssertionError("Patrol " + p.position() + " hp=" + p.getHealth());
        if (!foe.isAlive()) {
            if (shots == 0 || foe.getLastHurtByMob() != p || p.getInventory().countItem(Items.DIAMOND_PICKAXE) != 1
                    || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                    || !p.getItemBySlot(EquipmentSlot.LEGS).is(Items.DIAMOND_LEGGINGS))
                throw new AssertionError("Missing duel or lost gear");
            if (bank && (p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_BLOCKED_BY_SHIELD) < 100
                    || !p.getOffhandItem().is(Items.SHIELD) || p.getInventory().countItem(Items.COBBLESTONE) != 2
                    || !level.getBlockState(start.south().below()).is(Blocks.COBBLESTONE)
                    || !level.getBlockState(start.south(2).below()).is(Blocks.COBBLESTONE)))
                throw new AssertionError("Expected two paid supports and a shield defense");
            if (!bank && (!p.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                    || !p.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS)
                    || p.getBlockY() <= start.getY() || !level.getBlockState(start.above(3)).is(Blocks.DIRT)))
                throw new AssertionError("Expected the intact stair and full suit");
            Olympus.LOG.info("PATROL_CLEARED t={} pos={} hp={} shots={}", elapsed, p.position(), p.getHealth(), shots);
            return true;
        }
        return false;
    }
}
