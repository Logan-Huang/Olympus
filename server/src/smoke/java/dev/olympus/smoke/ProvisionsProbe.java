package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
    private final boolean crowded = Boolean.getBoolean("olympus.test.crowdedMeal");
    private final boolean packed = Boolean.getBoolean("olympus.test.packedMeal");
    private final boolean ridge = Boolean.getBoolean("olympus.test.ridgeMeal");
    private final dev.olympus.server.RecoveryShiftProbe shift =
            dev.olympus.server.RecoveryShiftProbe.select(System.getProperty("olympus.test.returnMeal", ""));
    private final dev.olympus.server.SharedPantryProbe pantry = "sharedPantry".equals(System.getProperty("olympus.test.returnMeal"))
            ? new dev.olympus.server.SharedPantryProbe() : null;
    private final dev.olympus.server.MealReturnProbe home = (Boolean.getBoolean("olympus.test.returnMeal")
            || "grove".equals(System.getProperty("olympus.test.returnMeal")))
            ? new dev.olympus.server.MealReturnProbe() : null;

    int limit() { return home == null ? 3200 : 7800; }

    /** Set up both ends of a failed hillside rendezvous on a fresh copy of the seed. */
    private static Vec3 landing(ServerLevel level, BlockPos center) {
        level.getChunkAt(center);
        return BlockPos.betweenClosedStream(center.offset(-3,-5,-3), center.offset(3,5,3))
                .map(BlockPos::immutable).filter(at -> level.getBlockState(at.below()).isSolidRender()
                        && level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir())
                .min(java.util.Comparator.comparingDouble(center::distSqr))
                .map(Vec3::atBottomCenterOf).orElseThrow();
    }

    boolean tick(MinecraftServer server, Consumer<String> command, boolean aid) {
        if (pantry != null && aid) return pantry.tick(server, command);
        var helper = server.getPlayerList().getPlayerByName("AI.Hermes");
        var neighbour = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (crowded && (neighbour == null || ticks == 0 && !neighbour.onGround())) return false;
        if (aid && (helper == null || ticks == 0 && !helper.onGround())) return false;
        var p = server.getPlayerList().getPlayerByName("AI.Demeter");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        if (shift != null && aid) return shift.tick(p, helper, command);
        if (home != null) return home.tick(p, command);
        if (++ticks == 1) {
            check(p.getInventory().isEmpty(), "Expected empty inventory");
            server.tickRateManager().setTickRate(60);
            p.setHealth(4);
            p.getFoodData().setFoodLevel(17);
            p.getFoodData().setSaturation(0);
            if (packed) {
                p.setHealth(10);
                p.getFoodData().setFoodLevel(0);
                for (int i = 0; i < 34; i++) p.getInventory().setItem(i, new ItemStack(Items.COBBLESTONE,64));
                p.getInventory().setItem(34, new ItemStack(Items.LEAF_LITTER,9));
                p.getInventory().setItem(35, new ItemStack(Items.DIAMOND_PICKAXE));
            }
            var pos = p.position().add(aid && Boolean.getBoolean("olympus.test.longMeal") ? 42 : 4, 0.1, 0);
            if (aid) {
                if (ridge) {
                    p.snapTo(landing(p.level(), new BlockPos(-23, 98, -15)));
                    p.connection.resetPosition();
                    pos = landing(p.level(), new BlockPos(-10, 103, -26));
                    check(p.distanceToSqr(pos) > 12*12 && pos.y - p.getY() >= 3, "Missing hillside approach");
                    org.slf4j.LoggerFactory.getLogger("olympus-test").info("RIDGE_MEAL helper={} patient={}", pos, p.position());
                }
                if (crowded) {
                    neighbour.snapTo(p.position().add(-1, 0, 0));
                    neighbour.connection.resetPosition();
                }
                helper.snapTo(pos);
                helper.connection.resetPosition();
                helper.getInventory().setItem(0, new ItemStack(packed ? Items.ROTTEN_FLESH : Items.BREAD, 2));
                command.accept("mode Hermes civilization");
            } else {
                var drop = new ItemEntity(p.level(), pos.x, pos.y, pos.z, new ItemStack(Items.BREAD));
                drop.setDeltaMovement(Vec3.ZERO);
                p.level().addFreshEntity(drop);
            }
            command.accept("mode Demeter civilization");
        }
        if (ridge) check(ticks < 1200, "Hill delivery failed " + helper.position() + " to " + p.position());
        if (packed) {
            var bag = p.getInventory();
            check(ticks < 1200, "Emergency meal never arrived");
            check(bag.countItem(Items.DIAMOND_PICKAXE) == 1 && bag.countItem(Items.COBBLESTONE) == 34 * 64,
                    "Lost mining kit or stone while making room");
            collected |= bag.countItem(Items.ROTTEN_FLESH) > 0;
            if (p.getFoodData().getFoodLevel() == 0) return false;
            check(ticks >= 200 && collected && bag.countItem(Items.ROTTEN_FLESH) == 0
                    && helper.getInventory().countItem(Items.ROTTEN_FLESH) == 1, "Emergency ration accounting failed");
            if (crowded) check(p.distanceTo(neighbour) > 2.3 && neighbour.getInventory().countItem(Items.ROTTEN_FLESH) == 0,
                    "Emergency pass failed to clear the crowd");
            org.slf4j.LoggerFactory.getLogger("olympus-test").info("PACKED_MEAL ticks={} retained=1 hunger={} kit=true",
                    ticks,p.getFoodData().getFoodLevel());
            return true;
        }
        collected |= p.getInventory().countItem(Items.BREAD) > 0;
        if (p.getHealth() <= 6) return false;
        check(collected && p.getInventory().countItem(Items.BREAD) == 0 && p.getFoodData().getFoodLevel() > 17,
                "No pickup and meal evidence");
        if (aid) {
            if (crowded) {
                check(p.distanceTo(neighbour) > 2.3 && neighbour.getInventory().countItem(Items.BREAD) == 0,
                        "Patient failed to leave the crowd for the handoff");
            }
            check(helper.getInventory().countItem(Items.BREAD) == 1, "Wrong ration count");
            org.slf4j.LoggerFactory.getLogger("olympus-test").info("MEAL_RUN ticks={} delivered=1 retained=1 health={}",
                    ticks, p.getHealth());
        }
        return true;
    }
}
