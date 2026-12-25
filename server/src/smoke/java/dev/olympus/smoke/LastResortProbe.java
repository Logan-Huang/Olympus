package dev.olympus.smoke;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Reproduce a stranded, injured worker without disabling the vanilla Hunger effect. */
final class LastResortProbe {
    private final String huntCase = System.getProperty("olympus.test.hungerHunt", "false");
    private final HungerHuntProbe hunt = huntCase.equals("false") || huntCase.equals("reserve")
            || huntCase.equals("fieldcook") || huntCase.equals("steak") || huntCase.equals("flesh") ? null : new HungerHuntProbe(huntCase);
    private int ticks;
    private boolean recoveredDrop;
    private net.minecraft.world.entity.animal.sheep.Sheep herd, named;
    private net.minecraft.world.phys.Vec3 start;

    private boolean fieldMeal(ServerPlayer p, Consumer<String> command) {
        var bag = p.getInventory();
        if (ticks == 1) {
            var level = p.level();
            level.getServer().tickRateManager().setTickRate(80);
            start = p.position();
            herd = net.minecraft.world.entity.EntityTypes.SHEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            named = net.minecraft.world.entity.EntityTypes.SHEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            herd.setNoAi(true);
            named.setNoAi(true);
            named.setCustomName(net.minecraft.network.chat.Component.literal("Pet"));
            herd.snapTo(start.add(18, 0, 0), 0, 0);
            named.snapTo(start.add(0, 0, 3), 0, 0);
            check(level.addFreshEntity(herd) && level.addFreshEntity(named), "No animals");
            bag.setItem(4, new ItemStack(Items.STONE_AXE));
            wound(p);
            p.setHealth(5);
            command.accept("mode Atlas civilization");
        }
        if (ticks <= 250) check(herd.getHealth() == herd.getMaxHealth() && p.position().distanceTo(start) < 1,
                "Hunt started without combat permission");
        if (ticks == 250) command.accept("combat Atlas true");
        check(named.getHealth() == named.getMaxHealth() && !p.isSprinting(), "Unsafe recovery");
        recoveredDrop |= bag.countItem(Items.MUTTON) > 0;
        if (p.getHealth() <= 6) return false;
        check(recoveredDrop && !herd.isAlive() && p.getFoodData().getFoodLevel() >= 17
                && p.position().distanceTo(start) > 15 && bag.getNonEquipmentItems().stream()
                .anyMatch(s -> s.is(Items.STONE_AXE) && s.getDamageValue() > 0), "No paid field recovery");
        LoggerFactory.getLogger("olympus-test").info("FIELD_MEAL ticks={} food={} health={} travelled={} petSafe=true",
                ticks, p.getFoodData().getFoodLevel(), p.getHealth(), p.position().distanceTo(start));
        return true;
    }

    private boolean shaft(ServerPlayer p, Consumer<String> command) {
        boolean pocket = huntCase.equals("pocket");
        boolean cavern = huntCase.equals("cavern");
        boolean ravine = huntCase.equals("ravine");
        boolean buried = huntCase.equals("buried");
        int floor = huntCase.equals("highshaft") ? 98 : buried ? 21 : 26;
        if (++ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(80);
            var base = p.blockPosition().atY(floor);
            for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) for (int y = -1; y < 5; y++) {
                boolean tunnel = x == 0 && Math.abs(z) <= (pocket ? 0 : 2) && y >= 0 && y < 2;
                if (pocket && y == 0 && Math.abs(x) + Math.abs(z) == 1) {
                    p.level().setBlockAndUpdate(base.offset(x, y, z), Blocks.COBBLESTONE.defaultBlockState());
                    continue;
                }
                p.level().setBlockAndUpdate(base.offset(x, y, z), (tunnel ? Blocks.AIR : Blocks.DIORITE).defaultBlockState());
            }
            if (ravine) {
                for (int y = 0; y < 5; y++) p.level().setBlockAndUpdate(base.above(y), Blocks.AIR.defaultBlockState());
            }
            if (cavern) {
                for (int y = 2; y < 5; y++) p.level().setBlockAndUpdate(base.above(y), Blocks.AIR.defaultBlockState());
                p.level().setBlockAndUpdate(base.above(28), Blocks.STONE.defaultBlockState());
            }
            p.snapTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(base).add(0.014, 0, 0.19999998), 0, 0);
            p.connection.resetPosition();
            p.setHealth(1);
            p.getFoodData().setFoodLevel(0);
            p.getFoodData().setSaturation(0);
            if (pocket) p.getInventory().add(new ItemStack(Items.DIRT, 4));
            if (buried) {
                wound(p);
                p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 17));
                p.getInventory().add(new ItemStack(Items.STICK, 7));
                p.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
                p.level().setBlockAndUpdate(base.above(2), Blocks.GRAVEL.defaultBlockState());
                return false;
            }
            p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
            command.accept("mode Atlas civilization");
        }
        if (buried && ticks == 25) {
            check(p.level().getBlockState(p.blockPosition()).is(Blocks.GRAVEL) && !p.isInWall(),
                    "Gravel must settle around feet, leaving eyes clear");
            command.accept("mode Atlas civilization");
        }
        check(ticks < (buried ? 1600 : 900) && p.isAlive(), "Stranded in shaft " + p.position());
        if (!p.onGround() || p.getBlockY() < floor + 5) return false;
        if (pocket) check(p.getInventory().countItem(Items.DIRT) == 3, "Expected one paid support");
        if (buried) check(p.getInventory().countItem(Items.GRAVEL) + p.getInventory().countItem(Items.FLINT) == 1,
                "Missing released gravel");
        if (buried) check(p.getInventory().countItem(Items.WOODEN_PICKAXE) == 1
                && p.getInventory().countItem(Items.CRAFTING_TABLE) == 1
                && p.getInventory().countItem(Items.STICK) == 5
                && p.getInventory().countItem(Items.OAK_PLANKS) == 14, "Expected paid rescue tool and reclaimed table");
        check(p.getInventory().countItem(Items.DIORITE) >= 3 && p.getFoodData().getFoodLevel() <= (buried ? 17 : 0)
                && p.getHealth() == (buried ? 3 : 1), "Expected paid ascent at critical health");
        LoggerFactory.getLogger("olympus-test").info("SHAFT_EXIT ticks={} y={} rock={} hp={} food={}", ticks,
                p.getBlockY(), p.getInventory().countItem(Items.DIORITE), p.getHealth(), p.getFoodData().getFoodLevel());
        return true;
    }

    /**
     * Thirteen health and sixteen food: nothing heals, and nothing is urgent. Beef in the pack, with a furnace's worth of
     * stone or without. Or only what the last zombies dropped.
     */
    private boolean sore(ServerPlayer p, Consumer<String> command) {
        var bag = p.getInventory();
        boolean cook = huntCase.equals("fieldcook");
        var food = huntCase.equals("flesh") ? Items.ROTTEN_FLESH : Items.BEEF;
        if (++ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(80);
            bag.add(new ItemStack(food, food == Items.BEEF ? 2 : 4));
            bag.add(new ItemStack(Items.STONE_AXE));
            if (cook) {
                bag.add(new ItemStack(Items.STONE_PICKAXE));
                bag.add(new ItemStack(Items.CRAFTING_TABLE));
                bag.add(new ItemStack(Items.COBBLESTONE, 8));
                bag.add(new ItemStack(Items.OAK_PLANKS, 4));
                // Coal burns for a long time after two steaks. The furnace still comes along.
                bag.add(new ItemStack(Items.COAL, 2));
            }
            p.setHealth(13);
            p.getFoodData().setFoodLevel(16);
            p.getFoodData().setSaturation(0);
            command.accept("mode Atlas civilization");
        }
        check(ticks < 3000 && p.isAlive(), "Still sore at " + p.position() + " health=" + p.getHealth()
                + " food=" + p.getFoodData().getFoodLevel() + " left=" + bag.countItem(food));
        recoveredDrop |= bag.countItem(Items.COOKED_BEEF) > 0;
        if (!cook && ticks < 1200) check(bag.countItem(food) == (food == Items.BEEF ? 2 : 4), "Ate it raw before anybody could help");
        if (p.getHealth() < (food == Items.BEEF ? 15 : 17)) return false;
        check(cook == recoveredDrop, "Expected " + (cook ? "a cooked meal" : "a raw one"));
        // The furnace goes back in the pack before the walk to the next job.
        if (cook && bag.countItem(Items.FURNACE) == 0) return false;
        LoggerFactory.getLogger("olympus-test").info("SORE_MEAL mode={} ticks={} food={} health={} cooked={} left={} furnace={}", huntCase,
                ticks, p.getFoodData().getFoodLevel(), p.getHealth(), recoveredDrop, bag.countItem(food), bag.countItem(Items.FURNACE));
        return true;
    }

    boolean tick(ServerPlayer p, Consumer<String> command) {
        if (huntCase.equals("fieldcook") || huntCase.equals("steak") || huntCase.equals("flesh")) return sore(p, command);
        if (huntCase.equals("reserve")) return reserve(p, command);
        if (huntCase.equals("shaft") || huntCase.equals("highshaft") || huntCase.equals("pocket")
                || huntCase.equals("cavern") || huntCase.equals("ravine") || huntCase.equals("buried")) return shaft(p, command);
        if (hunt != null) return hunt.tick(p, command);
        check(p.isAlive() && ++ticks < (Boolean.getBoolean("olympus.test.strandedMeal") ? 1600 : 1050),
                "No recovery, health=" + p.getHealth());
        if (Boolean.getBoolean("olympus.test.fieldMeal")) return fieldMeal(p, command);
        if (Boolean.getBoolean("olympus.test.strandedMeal")) return stranded(p, command);
        var bag = p.getInventory();
        boolean raw = Boolean.getBoolean("olympus.test.rawMeal");
        if (ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(80);
            bag.setItem(0, new ItemStack(Items.ROTTEN_FLESH, 2));
            bag.setItem(8, new ItemStack(Items.BREAD));
            wound(p);
            command.accept("mode Atlas civilization");
        }
        if (ticks == 70) {
            check(bag.countItem(Items.BREAD) == 0, "Should eat safe food first");
            if (raw) {
                bag.setItem(1, new ItemStack(Items.POISONOUS_POTATO));
                bag.setItem(2, new ItemStack(Items.CHICKEN));
                bag.setItem(3, new ItemStack(Items.PUFFERFISH));
                var at = p.position().add(5, 0.1, 0);
                var drop = new net.minecraft.world.entity.item.ItemEntity(p.level(), at.x, at.y, at.z,
                        new ItemStack(Items.BEEF));
                drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
                p.level().addFreshEntity(drop);
            }
            wound(p);
        }
        if (ticks < 265) check(bag.countItem(Items.ROTTEN_FLESH) == 2, "Used reserve before asking for help");
        if (raw && ticks >= 70) {
            recoveredDrop |= bag.countItem(Items.BEEF) == 1;
            check(bag.countItem(Items.POISONOUS_POTATO) == 1 && bag.countItem(Items.CHICKEN) == 1
                    && bag.countItem(Items.PUFFERFISH) == 1 && bag.countItem(Items.ROTTEN_FLESH) == 2,
                    "A safe emergency ration should take priority");
            if (ticks < 265 && recoveredDrop) check(bag.countItem(Items.BEEF) == 1, "Ate raw before rescue window");
            if (ticks < 305 || p.getHealth() <= 6) return false;
            check(recoveredDrop && bag.countItem(Items.BEEF) == 0, "No pickup and consumption evidence");
            LoggerFactory.getLogger("olympus-test").info("LAST_RESORT breads=1 raw_beef=1 unsafe=0 health={}", p.getHealth());
            return true;
        }
        if (ticks < 305 || p.getHealth() <= 6) return false;
        int used = 2 - bag.countItem(Items.ROTTEN_FLESH);
        check(used >= 1 && used <= 2, "Expected at least one emergency ration");
        LoggerFactory.getLogger("olympus-test").info("LAST_RESORT breads=1 emergency={} health={}", used, p.getHealth());
        return true;
    }

    private boolean reserve(ServerPlayer p, Consumer<String> command) {
        var bag = p.getInventory();
        if (++ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(100);
            bag.setItem(0, new ItemStack(Items.ROTTEN_FLESH, 2));
            for (int i = 1; i < 36; i++) bag.setItem(i, new ItemStack(Items.COBBLESTONE,64));
            p.setHealth(18);
            p.getFoodData().setFoodLevel(3);
            p.getFoodData().setSaturation(0);
            command.accept("mode Atlas civilization");
        }
        check(ticks < 1050 && p.getHealth() == 18, "No reserve meal before starvation");
        if (ticks <= 600) check(bag.countItem(Items.ROTTEN_FLESH) == 2, "Reserve spent before the rescue window");
        if (bag.countItem(Items.ROTTEN_FLESH) == 2) return false;
        check(p.getFoodData().getFoodLevel() >= 7 && bag.countItem(Items.ROTTEN_FLESH) == 1
                && bag.countItem(Items.COBBLESTONE) == 35 * 64, "Unexpected meal inventory");
        LoggerFactory.getLogger("olympus-test").info("RESERVE_MEAL ticks={} food={} hp={} remaining=1", ticks,
                p.getFoodData().getFoodLevel(), p.getHealth());
        return true;
    }

    private boolean stranded(ServerPlayer p, Consumer<String> command) {
        if (ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(80);
            start = p.position();
            wound(p);
            var at = start.add(5, .1, 0);
            var drop = new net.minecraft.world.entity.item.ItemEntity(p.level(), at.x, at.y, at.z,
                    new ItemStack(Items.ROTTEN_FLESH, 2));
            drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            check(p.level().addFreshEntity(drop), "No relief drop");
            command.accept("mode Atlas civilization");
        }
        int carried = p.getInventory().countItem(Items.ROTTEN_FLESH);
        if (ticks < 600) check(carried == 0 && p.getFoodData().getFoodLevel() == 17,
                "Did not allow time for a donor");
        recoveredDrop |= carried == 2;
        if (p.getHealth() <= 6) return false;
        check(recoveredDrop && carried < 2 && p.position().distanceTo(start) > 2,
                "No verified pickup, consumption or movement");
        LoggerFactory.getLogger("olympus-test").info("STRANDED healFrom=3 hungerFrom=17 health={} ticks={}", p.getHealth(), ticks);
        return true;
    }

    private void wound(ServerPlayer p) {
        p.setHealth(3);
        p.getFoodData().setFoodLevel(17);
        p.getFoodData().setSaturation(0);
    }
}
