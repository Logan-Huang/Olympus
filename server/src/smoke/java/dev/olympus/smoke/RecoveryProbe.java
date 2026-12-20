package dev.olympus.smoke;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable fixture only. Set a known nearby world spawn. The server chooses Atlas's respawn. */
final class RecoveryProbe {
    private final boolean distant = Boolean.getBoolean("olympus.test.distantRecovery");
    private ServerPlayer original;
    private LevelData.RespawnData spawn;
    private int radius;
    private int ticks;
    private int collected;
    private Vec3 death;
    private Vec3 previous;
    private double walked;
    private boolean interrupted;

    boolean tick(ServerPlayer atlas) {
        check(++ticks < (distant ? 900 : 300), "Recovery timeout, walked " + walked);
        if (atlas == null) return false;
        var level = atlas.level();
        var rules = level.getGameRules();
        var inventory = atlas.getInventory();
        if (original == null) {
            if (!atlas.onGround() || ticks < 10) return false;
            original = atlas;
            death = atlas.position();
            spawn = level.getRespawnData();
            radius = rules.get(GameRules.RESPAWN_RADIUS);
            rules.set(GameRules.RESPAWN_RADIUS, 0, level.getServer());
            level.setRespawnData(LevelData.RespawnData.of(level.dimension(), atlas.blockPosition().east(distant ? 64 : 9), 0, 0));
            inventory.clearContent();
            inventory.setItem(2, new ItemStack(Items.COPPER_INGOT, 3));
            inventory.setItem(19, new ItemStack(Items.STRING, 2));
            check(atlas.hurtServer(level, atlas.damageSources().genericKill(), 1000), "Death rejected");
            var drops = level.getEntitiesOfClass(ItemEntity.class, atlas.getBoundingBox().inflate(2),
                    item -> item.getItem().is(Items.COPPER_INGOT) || item.getItem().is(Items.STRING));
            check(drops.size() == 2 && inventory.isEmpty(), "Death did not scatter both stacks");
            return false;
        }
        if (atlas == original) return false;
        if (previous == null) {
            rules.set(GameRules.RESPAWN_RADIUS, radius, level.getServer());
            level.setRespawnData(spawn);
            check(original.getUUID().equals(atlas.getUUID()) && atlas.isAlive() && inventory.isEmpty(),
                    "Respawn identity or items restored");
            check(atlas.position().distanceTo(death) > (distant ? 62 : 7), "Respawn too close to drops " + death + " to " + atlas.position());
        } else {
            var delta = atlas.position().subtract(previous);
            check(delta.length() < 0.55, "Recovery moved the player non-physically");
            walked += delta.horizontalDistance();
        }
        previous = atlas.position();
        if (distant && Boolean.getBoolean("olympus.test.recoveryMeal")) {
            if (!interrupted && walked > 16) {
                interrupted = true;
                atlas.setHealth(5);
                atlas.getFoodData().setFoodLevel(17);
                atlas.getFoodData().setSaturation(0);
                inventory.setItem(6, new ItemStack(Items.BREAD));
            }
            if (walked > 24) check(interrupted && inventory.countItem(Items.BREAD) == 0 && atlas.getHealth() > 6,
                    "Recovery did not yield for a real meal");
        }
        if (inventory.countItem(Items.COPPER_INGOT) != 3 || inventory.countItem(Items.STRING) != 2) return false;
        if (++collected < 3) return false;
        check(walked > (distant ? 57 : 2), "No physical walk to pickups");
        LoggerFactory.getLogger("olympus-test").info("RECOVERY stacks=2 items=5 walked={} ticks={}", walked, ticks);
        return true;
    }
}
