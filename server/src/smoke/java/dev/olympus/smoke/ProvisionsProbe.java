package dev.olympus.smoke;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;
import static dev.olympus.smoke.ServerScenario.check;

/** A visible test drop beside an injured player. Recovery must use real pickup, eating and regeneration. */
final class ProvisionsProbe {
    private int ticks;
    private boolean collected;

    boolean tick(MinecraftServer server, Consumer<String> command, boolean aid) {
        var helper = server.getPlayerList().getPlayerByName("AI.Hermes");
        if (aid && (helper == null || ticks == 0 && !helper.onGround())) return false;
        var p = server.getPlayerList().getPlayerByName("AI.Demeter");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        if (++ticks == 1) {
            check(p.getInventory().isEmpty(), "Expected empty inventory");
            server.tickRateManager().setTickRate(60);
            p.setHealth(4);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            var pos = p.position().add(aid && Boolean.getBoolean("olympus.test.longMeal") ? 42 : 4, 0.1, 0);
            if (aid) {
                helper.snapTo(pos);
                helper.connection.resetPosition();
                helper.getInventory().setItem(0, new ItemStack(Items.BREAD, 2));
                command.accept("mode Hermes civilization");
            } else {
                var drop = new ItemEntity(p.level(), pos.x, pos.y, pos.z, new ItemStack(Items.BREAD));
                drop.setDeltaMovement(Vec3.ZERO);
                p.level().addFreshEntity(drop);
            }
            command.accept("mode Demeter civilization");
        }
        collected |= p.getInventory().countItem(Items.BREAD) > 0;
        if (p.getHealth() <= 6) return false;
        check(collected && p.getInventory().countItem(Items.BREAD) == 0 && p.getFoodData().getFoodLevel() > 17,
                "No pickup and meal evidence");
        if (aid) {
            check(helper.getInventory().countItem(Items.BREAD) == 1, "Wrong ration count");
            org.slf4j.LoggerFactory.getLogger("olympus-test").info("MEAL_RUN ticks={} delivered=1 retained=1 health={}",
                    ticks, p.getHealth());
        }
        return true;
    }
}
