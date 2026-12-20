package dev.olympus.smoke;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Isolated flat-ground endurance drill with ordinary pursuit, damage and attack cooldown. */
final class SpacingProbe {
    private int ticks;
    private int spawned;
    private int next = 50;
    private int guardSteps;
    private double x;
    private double z;
    private Mob husk;
    private ItemStack axe;

    boolean tick(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        check(p.isAlive() && ++ticks < 480, "Fighting stalled at " + p.position() + " with " + p.getHealth());
        if (ticks == 1) {
            level.getServer().tickRateManager().setTickRate(55);
            axe = new ItemStack(Items.STONE_AXE);
            p.getInventory().setItem(0, axe);
            x = p.getX();
            z = p.getZ();
            command.accept("combat Atlas true");
        }
        if (husk == null && ticks >= next) {
            husk = EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
            check(husk != null, "No opponent");
            husk.snapTo(p.position().add(3.8, 0, 0), 90, 0);
            check(level.addFreshEntity(husk), "Cannot start encounter");
            husk.setTarget(p);
            spawned++;
        }
        if (husk == null) return false;
        // Spacing: while the weapon recharges, step back or sideways and keep facing the husk.
        var toward = husk.position().subtract(p.position()).horizontal().normalize();
        var moved = new net.minecraft.world.phys.Vec3(p.getX() - x, 0, p.getZ() - z);
        if (moved.length() > 0.03 && moved.dot(toward) <= 0.01 && p.getAttackStrengthScale(0) < 0.92 && p.hurtTime == 0
                && p.getLookAngle().dot(husk.position().subtract(p.position()).normalize()) > 0.65) guardSteps++;
        x = p.getX();
        z = p.getZ();
        if (husk.isAlive()) return false;
        check(husk.getLastHurtByMob() == p, "Unexpected attacker");
        husk = null;
        next = ticks + 55;
        if (spawned < 2) return false;
        check(axe.getDamageValue() >= 4 && guardSteps > 0 && p.getHealth() >= 10,
                "Combat result wear=" + axe.getDamageValue() + " steps=" + guardSteps + " health=" + p.getHealth());
        LoggerFactory.getLogger("olympus-test").info("SPACING defeated=2 guardTicks={} wear={} health={}",
                guardSteps, axe.getDamageValue(), p.getHealth());
        return true;
    }
}
