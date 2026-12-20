package dev.olympus.smoke;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Disposable phase 72. No rations in inventory. Exercise the actual civilization reflex loop. */
final class HungerHuntProbe {
    private final String mode;
    private Animal adult, pet, baby, penned;
    private Item ingredient, weapon;
    private Vec3 origin;
    private boolean lifted, cooked;
    private int ticks;

    HungerHuntProbe(String mode) { this.mode = mode; }

    boolean tick(ServerPlayer p, Consumer<String> command) {
        if (ticks == 0 && !p.onGround()) return false;
        var bag = p.getInventory();
        var food = p.getFoodData();
        if (++ticks == 1) {
            var world = p.level();
            world.getServer().tickRateManager().setTickRate(80);
            origin = p.position();
            check(bag.isEmpty(), "Fresh pack expected");
            pet = EntityTypes.SHEEP.create(world, EntitySpawnReason.EVENT);
            pet.setCustomName(Component.literal("Pet"));
            baby = EntityTypes.COW.create(world, EntitySpawnReason.EVENT);
            baby.setAge(-4000);
            penned = EntityTypes.PIG.create(world, EntitySpawnReason.EVENT);
            spawn(p, pet, 0, 3);
            spawn(p, baby, 2, 2);
            spawn(p, penned, 0, -5);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                if (x != 0 || z != 0) world.setBlockAndUpdate(penned.blockPosition().offset(x, 0, z),
                        Blocks.OAK_FENCE.defaultBlockState());
            switch (mode) {
                case "true", "cow", "moving", "hungry" -> {
                    adult = EntityTypes.COW.create(world, EntitySpawnReason.EVENT);
                    ingredient = Items.BEEF;
                }
                case "sheep" -> {
                    adult = EntityTypes.SHEEP.create(world, EntitySpawnReason.EVENT);
                    weapon = Items.STONE_SWORD;
                    ingredient = Items.MUTTON;
                }
                case "pig", "night" -> {
                    adult = EntityTypes.PIG.create(world, EntitySpawnReason.EVENT);
                    weapon = Items.STONE_AXE;
                    ingredient = Items.PORKCHOP;
                    if (mode.equals("night")) world.clockManager().setTotalTicks(
                            world.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                                    .getOrThrow(WorldClocks.OVERWORLD), 14000L);
                }
                case "poultry", "chicken" -> {
                    adult = EntityTypes.CHICKEN.create(world, EntitySpawnReason.EVENT);
                    ingredient = Items.CHICKEN;
                    weapon = Items.STONE_AXE;
                    if (mode.equals("poultry")) {
                        world.setBlockAndUpdate(p.blockPosition().offset(7, 0, 2), Blocks.FURNACE.defaultBlockState());
                        bag.add(new ItemStack(Items.OAK_PLANKS));
                    }
                }
                default -> throw new IllegalArgumentException("Unknown hunt case");
            }
            if (weapon != null) bag.add(new ItemStack(weapon));
            spawn(p, adult, mode.equals("cow") || mode.equals("true") ? 31 : 8, 0);
            if (mode.equals("moving")) adult.setNoAi(false);
            food.setFoodLevel(mode.equals("hungry") ? 8 : 0);
            food.setSaturation(0);
            p.setHealth(mode.equals("pig") ? 5 : 18);
            command.accept("mode Atlas civilization");
            command.accept("combat Atlas true");
        }
        check(ticks < 1200 && p.isAlive(), "No recovery " + mode + " at " + p.position()
                + " adult HP " + adult.getHealth() + " food " + food.getFoodLevel());
        check(pet.getHealth() == pet.getMaxHealth() && baby.getHealth() == baby.getMaxHealth()
                && penned.getHealth() == penned.getMaxHealth(), "Protected livestock harmed");
        lifted |= bag.countItem(ingredient) > 0;
        cooked |= bag.countItem(Items.COOKED_CHICKEN) > 0;
        if (food.getFoodLevel() <= (mode.equals("hungry") ? 8 : 0)) return false;
        check(lifted && !adult.isAlive() && origin.distanceTo(p.position()) >= 5,
                "No real walk, kill and pickup. Retrieved=" + lifted + " adult=" + adult.isAlive()
                        + " distance=" + origin.distanceTo(p.position()));
        if (weapon != null) check(bag.getNonEquipmentItems().stream()
                .anyMatch(s -> s.is(weapon) && s.getDamageValue() > 0), "Tool not used");
        if (mode.equals("poultry")) check(cooked && bag.countItem(Items.OAK_PLANKS) == 0
                && bag.countItem(Items.COOKED_CHICKEN) == 0 && food.getFoodLevel() >= 6, "No paid poultry cook");
        LoggerFactory.getLogger("olympus-test").info(
                "HUNGER_HUNT mode={} ticks={} food={} health={} distance={} cooked={} protected=3",
                mode, ticks, food.getFoodLevel(), p.getHealth(), origin.distanceTo(p.position()), cooked);
        return true;
    }

    private void spawn(ServerPlayer p, Animal animal, int x, int z) {
        animal.setNoAi(true);
        animal.snapTo(origin.add(x, 0, z), 0, 0);
        check(p.level().addFreshEntity(animal), "Hunt fixture spawn failed");
    }
}
