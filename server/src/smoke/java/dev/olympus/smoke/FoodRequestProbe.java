package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Moderate hunger with full health. The recipient must pay for their own food
 * when possible, and keep their tools through a real, verified thrown ration. */
final class FoodRequestProbe {
    private boolean invited;
    private int ticks, stage, seen;
    private boolean baked, cooked, received;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            command.accept("spawn Demeter");
            invited = true;
        }
        var donor = server.getPlayerList().getPlayerByName("AI.Atlas");
        var worker = server.getPlayerList().getPlayerByName("AI.Demeter");
        if (donor == null || worker == null || ticks == 0 && !worker.onGround()) return false;
        var bag = worker.getInventory();
        var pantry = donor.getInventory();
        var food = worker.getFoodData();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            check(bag.isEmpty() && pantry.isEmpty(), "Expected empty packs");
            worker.snapTo(new Vec3(.5, -60, .5));
            donor.snapTo(new Vec3(9.5, -60, .5));
            for (var p : java.util.List.of(worker, donor)) p.connection.resetPosition();
            worker.level().setBlockAndUpdate(new BlockPos(0,-60,2), Blocks.CRAFTING_TABLE.defaultBlockState());
            worker.level().setBlockAndUpdate(new BlockPos(0,-60,-2), Blocks.FURNACE.defaultBlockState());
            bag.setItem(1, new ItemStack(Items.WHEAT, 3));
            bag.setItem(2, new ItemStack(Items.STONE_AXE));
            bag.setItem(3, new ItemStack(Items.PUFFERFISH));
            pantry.setItem(0, new ItemStack(Items.IRON_AXE));
            pantry.setItem(1, new ItemStack(Items.BREAD, 2));
            hungry(worker);
            command.accept("mode Demeter civilization");
        }
        check(ticks < 1550 && (stage == 3 || worker.getHealth() > 18), "No meal at stage " + stage);
        if (stage == 0) {
            baked |= bag.countItem(Items.BREAD) > 0;
            if (food.getFoodLevel() < 16 || seen++ == 0) return false;
            seen = 0;
            check(baked && bag.countItem(Items.WHEAT) == 0 && bag.countItem(Items.BREAD) == 0,
                    "No bread debit and consumption");
            hungry(worker);
            bag.setItem(4, new ItemStack(Items.BEEF));
            bag.setItem(5, new ItemStack(Items.OAK_PLANKS));
            stage++;
        } else if (stage == 1) {
            cooked |= bag.countItem(Items.COOKED_BEEF) > 0;
            if (food.getFoodLevel() < 16 || seen++ == 0) return false;
            seen = 0;
            check(cooked && bag.countItem(Items.BEEF) == 0 && bag.countItem(Items.COOKED_BEEF) == 0
                    && bag.countItem(Items.OAK_PLANKS) == 0, "No paid cooking");
            hungry(worker);
            command.accept("mode Atlas civilization");
            stage++;
        } else if (stage == 2) {
            received |= bag.countItem(Items.BREAD) == 1;
            if (food.getFoodLevel() < 16 || seen++ == 0) return false;
            check(received && bag.countItem(Items.BREAD) == 0 && pantry.countItem(Items.BREAD) == 1
                    && bag.countItem(Items.STONE_AXE) == 1 && pantry.countItem(Items.IRON_AXE) == 1
                    && bag.countItem(Items.PUFFERFISH) == 1, "Missing ration or equipment");
            worker.snapTo(new Vec3(-19.5, -60, .5));
            worker.connection.resetPosition();
            worker.setHealth(5.333f);
            food.setFoodLevel(17);
            food.setSaturation(0);
            received = false;
            stage++;
        } else {
            received |= bag.countItem(Items.BREAD) == 1;
            if (food.getFoodLevel() < 18 || worker.getHealth() <= 6) return false;
            check(received && bag.countItem(Items.BREAD) == 0 && pantry.countItem(Items.BREAD) == 0
                    && worker.getX() > -17 && bag.countItem(Items.PUFFERFISH) == 1,
                    "Patient never met the donor or failed to consume the last ration");
            LoggerFactory.getLogger("olympus-test").info(
                    "FOOD_REQUEST ticks={} health={} baked=1 cooked=1 received=1 retained=1 axes=2 unsafe=0 emergency=1 patientX={}",
                    ticks, worker.getHealth(), worker.getX());
            return true;
        }
        return false;
    }

    private static void hungry(ServerPlayer p) {
        p.getFoodData().setFoodLevel(12);
        p.getFoodData().setSaturation(0);
    }
}
