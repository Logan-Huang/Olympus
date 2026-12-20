package dev.olympus.smoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** A disposable arena with two simulated players. No human identity or consent fixture. */
final class SparProbe {
    private int t;
    private int injured;
    private int struck;
    private float hp;
    private boolean closed;
    private boolean moved;
    private boolean airborne;
    private Vec3 origin;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var a = server.getPlayerList().getPlayerByName("AI.Atlas");
        var b = server.getPlayerList().getPlayerByName("AI.Ares");
        if (t == 0) { command.accept("spawn Ares"); t++; return false; }
        if (b == null || t == 1 && !b.onGround()) return false;
        check(++t < 450 && a.isAlive() && b.isAlive(), "Practice never reached first contact");
        if (t == 2) {
            server.tickRateManager().setTickRate(65);
            origin = a.position();
            b.snapTo(origin.add(4.8,0,0));
            command.accept("talk Atlas does anyone have diamond armor yet");
            b.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
            a.getInventory().setItem(1, new ItemStack(Items.STONE_AXE));
            b.getInventory().setItem(1, new ItemStack(Items.STONE_AXE));
            command.accept("talk Atlas does anyone have diamond armor yet");
            command.accept("combat Atlas true");
            command.accept("combat Ares true");
        }
        if (t == 12) command.accept("spar Atlas Ares");
        if (t == 23) command.accept("cancel Atlas");
        if (t == 76) {
            check(a.getHealth()+b.getHealth()==40 && a.distanceTo(b)>4, "Partner attacked after cancellation");
            command.accept("spar Atlas Ares");
        }
        if (t < 77) return false;
        moved |= a.distanceTo(b) < 3.5;
        airborne |= a.getY() > origin.y + .75 || b.getY() > origin.y + .75;
        int stamps = a.getLastHurtByMobTimestamp()+b.getLastHurtByMobTimestamp();
        if (!closed && stamps > 0) {
            var target = a.getHealth()<20 ? a : b;
            var other = target == a ? b : a;
            check(target.getLastDamageSource(1)!=null && target.getLastDamageSource(1).getDirectEntity()==other
                    && other.getHealth()==20 && target.getHealth()<20 && moved, "Unverified contact");
            check(other.getMainHandItem().is(Items.STONE_AXE) && other.getMainHandItem().getDamageValue()>0, "Missing axe wear");
            hp=target.getHealth();
            injured=stamps;
            struck=t;
            closed=true;
        }
        if (!closed) return false;
        check(stamps==injured,"Second strike after the first contact");
        if(t-struck<50) return false;
        LoggerFactory.getLogger("SparProbe").info("Practice verified approach={} airborne={} damage={} cooldown={}",moved,airborne,20-hp,t-struck);
        return true;
    }
}
