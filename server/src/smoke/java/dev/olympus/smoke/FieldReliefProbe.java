package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Nobody starts with food. Hermes can see an adult that Atlas cannot.
 * A hungry two-HP teammate needs five hunger restored to regenerate. */
final class FieldReliefProbe {
    private int ticks;
    private boolean invited, outbound, meal, raw, cooked;
    private Sheep animal, pet;
    private final boolean crowded = Boolean.getBoolean("olympus.test.crowdedMeal");

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Demeter");
            command.accept("spawn Hermes");
            if (crowded) command.accept("spawn Apollo");
        }
        var donor = server.getPlayerList().getPlayerByName("AI.Atlas");
        var patient = server.getPlayerList().getPlayerByName("AI.Demeter");
        var witness = server.getPlayerList().getPlayerByName("AI.Hermes");
        var neighbour = server.getPlayerList().getPlayerByName("AI.Apollo");
        if (crowded && neighbour == null) return false;
        if (donor == null || patient == null || witness == null) return false;
        var level = donor.level();
        var bag = donor.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            check(bag.isEmpty() && patient.getInventory().isEmpty() && witness.getInventory().isEmpty(),
                    "Expected no initial supplies");
            donor.snapTo(new Vec3(0.5, -60, 0.5));
            patient.snapTo(new Vec3(-4.5, -60, 0.5));
            if (crowded) {
                neighbour.snapTo(new Vec3(-5.5, -60, 0.5));
                neighbour.connection.resetPosition();
            }
            witness.snapTo(new Vec3(46.5, -60, 12.5));
            for (var p : java.util.List.of(donor, patient, witness)) p.connection.resetPosition();
            bag.setItem(0, new ItemStack(Items.OAK_LOG, 3));
            patient.getFoodData().setFoodLevel(13);
            patient.getFoodData().setSaturation(0);
            patient.setHealth(2);
            level.setBlockAndUpdate(new BlockPos(52, -60, 2), Blocks.FURNACE.defaultBlockState());
            pet = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
            animal = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
            pet.setNoAi(true);
            animal.setNoAi(true);
            pet.setCustomName(Component.literal("Friend"));
            pet.snapTo(45.5, -60, 9.5, 0, 0);
            animal.snapTo(52.5, -60, 0.5, 0, 0);
            check(level.addFreshEntity(pet) && level.addFreshEntity(animal), "Missing animals");
            command.accept("mode Demeter civilization");
            command.accept("mode Hermes civilization");
        }
        if (ticks == 94) {
            check(donor.distanceToSqr(animal) > 40 * 40 && witness.hasLineOfSight(animal), "Missing distant lead");
            command.accept("combat Atlas true");
            command.accept("mode Atlas civilization");
        }
        check(ticks < 2300 && patient.isAlive(), "No relief " + donor.position() + " health=" + patient.getHealth());
        check(pet.isAlive() && pet.getHealth() == pet.getMaxHealth() && patient.getX() < 0, "Pet harmed or patient pursued food");
        outbound |= donor.getX() > 49;
        raw |= bag.countItem(Items.MUTTON) > 0;
        cooked |= bag.countItem(Items.COOKED_MUTTON) > 0;
        meal |= patient.getInventory().countItem(Items.COOKED_MUTTON) > 0;
        if (ticks % 150 == 0) LoggerFactory.getLogger("olympus-test").info(
                "FIELD_RELIEF ticks={} at={} hunger={} health={}", ticks, donor.blockPosition(), patient.getFoodData().getFoodLevel(), patient.getHealth());
        if (patient.getHealth() <= 6) return false;
        if (crowded) check(neighbour.getInventory().isEmpty() && patient.getX() > -3.75,
                "Crowded pickup did not move away from the bystander");
        // Twelve planks paid for a bench, sticks, axe and one furnace burn.
        check(outbound && raw && cooked && meal && !animal.isAlive() && bag.countItem(Items.OAK_PLANKS) == 2
                && patient.getFoodData().getFoodLevel() >= 18 && patient.getInventory().countItem(Items.COOKED_MUTTON) == 0
                && bag.countItem(Items.CRAFTING_TABLE) == 1 && bag.countItem(Items.OAK_LOG) == 0
                && bag.getNonEquipmentItems().stream().anyMatch(s -> s.is(Items.WOODEN_AXE) && s.getDamageValue() > 0),
                "No paid harvest, cooking, pickup or recovery " + bag.getNonEquipmentItems());
        LoggerFactory.getLogger("olympus-test").info("FIELD_RELIEF ticks={} witnessed=Hermes served=Demeter hunger={} health={} petSafe=true",
                ticks, patient.getFoodData().getFoodLevel(), patient.getHealth());
        return true;
    }
}
