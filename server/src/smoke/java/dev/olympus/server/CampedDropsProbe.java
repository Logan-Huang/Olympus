package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A real arrow kill in an isolated arena. After the unarmed interval
 * supply equipment to test an early return. */
final class CampedDropsProbe {
    private static final Agent ATLAS = new Agent("Atlas", "Atlas");
    private EntityPlayerMPFake original;
    private Skeleton archer;
    private final boolean mounted;
    private SkeletonHorse horse;
    private float horseHealth;
    private BlockPos site;
    private int ticks, age;

    CampedDropsProbe(boolean mounted) { this.mounted = mounted; }

    boolean tick(EntityPlayerMPFake p, Consumer<String> command) {
        if (++ticks > 950) throw new AssertionError("Camped gear timeout at " + p.position());
        var level = p.level();
        if (original == null) {
            if (!p.onGround()) return false;
            original = p;
            site = p.blockPosition();
            // Leave a clear line from the west while preventing a dodge
            // out of the starting fixture before the first arrow lands.
            wall(p, true);
            var server = level.getServer();
            server.tickRateManager().setTickRate(80);
            command.accept("mode Atlas civilization");
            level.getGameRules().set(GameRules.RESPAWN_RADIUS, 0, server);
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), site.east(34), 0, 0));
            var pick = new ItemStack(Items.DIAMOND_PICKAXE);
            pick.setDamageValue(191);
            p.getInventory().setItem(0, pick);
            p.setHealth(1);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            archer = EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
            if (archer == null) throw new AssertionError("No skeleton");
            archer.snapTo(Vec3.atBottomCenterOf(site.west(4)), -90, 0);
            archer.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            archer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            if (!level.addFreshEntity(archer) || !p.hasLineOfSight(archer)) throw new AssertionError("No line of fire");
            if (mounted) {
                horse = EntityTypes.SKELETON_HORSE.create(level, EntitySpawnReason.EVENT);
                if (horse == null) throw new AssertionError("Missing horse");
                horse.snapTo(archer.position(), -90, 0);
                horse.setNoAi(true);
                horseHealth = horse.getHealth();
                if (!level.addFreshEntity(horse) || !archer.startRiding(horse, true, false))
                    throw new AssertionError("Missing rider");
            }
            archer.setTarget(p);
        }
        if (mounted && (!horse.isAlive() || horse.getHealth() != horseHealth || horse.hurtTime > 0
                || archer.isAlive() && archer.getVehicle() != horse)) {
            var damage = horse.getLastDamageSource(20);
            throw new AssertionError("Horse health=" + horse.getHealth() + "/" + horseHealth
                    + " vehicle=" + archer.getVehicle() + " source=" + damage
                    + " direct=" + (damage == null ? null : damage.getDirectEntity())
                    + " attacker=" + (damage == null ? null : damage.getEntity()));
        }
        if (p == original) return false;
        if (!p.isAlive() || age == 0 && original.getLastHurtByMob() != archer)
            throw new AssertionError("Missing attributed arrow death or died twice");
        var tasks = StockProbe.tasks();
        if (++age <= 100) {
            if (tasks.job(ATLAS) instanceof Recovery || p.position().distanceToSqr(Vec3.atBottomCenterOf(site)) < 24 * 24)
                throw new AssertionError("Went straight back unarmed at " + age + " ticks");
            if (age == 1) {
                wall(p, false);
                if (!p.getInventory().isEmpty()) throw new AssertionError("Expected empty respawn");
                command.accept("mode Atlas manual");
            }
            if (age == 90 && tasks.claims().salvage.plan(p, tasks.claims(), false) != null)
                throw new AssertionError("Unarmed retry ignored the last death");
            return false;
        }
        if (age == 101) {
            p.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
            if (mounted) {
                p.getInventory().setItem(1, new ItemStack(Items.DIAMOND_SWORD));
                p.getInventory().setItem(2, new ItemStack(Items.BOW));
                p.getInventory().setItem(3, new ItemStack(Items.ARROW, 12));
                // Isolate direct and sweeping hits from a skeleton's
                // own arrows bouncing off a shield into the mount.
                p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            } else p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            command.accept("combat Atlas true");
            command.accept("mode Atlas civilization");
        }
        if (archer.isAlive() || p.getInventory().countItem(Items.DIAMOND_PICKAXE) == 0) return false;
        if (archer.getLastHurtByMob() != p || p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.DIAMOND_PICKAXE) != 1
                || p.getInventory().getNonEquipmentItems().stream().noneMatch(
                s -> s.is(Items.DIAMOND_PICKAXE) && s.getDamageValue() == 191))
            throw new AssertionError("No attributed kill and original pick");
        if (mounted && (p.getInventory().getItem(0).getDamageValue() == 0
                || p.getInventory().getItem(1).getDamageValue() != 0 || p.getInventory().getItem(2).getDamageValue() != 0))
            throw new AssertionError("Expected a non-sweeping axe hit and no shots");
        Olympus.LOG.info("CAMP_CLEAR ticks={} age={} hp={} pickDamage=191 mounted={}", ticks, age, p.getHealth(), mounted);
        return true;
    }

    private void wall(EntityPlayerMPFake p, boolean build) {
        var block = build ? Blocks.STONE : Blocks.AIR;
        for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++)
            if (z != 0 || x == 1) for (int y = 0; y <= 2; y++)
                p.level().setBlockAndUpdate(site.offset(x, y, z), block.defaultBlockState());
    }
}
