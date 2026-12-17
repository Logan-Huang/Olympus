package dev.olympus.smoke;

import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Fixture setup is exclusive to the smoke mod. Every skill runs via the server command path. */
final class EquipmentProbe {
    private enum Stage { SPAWN, SETUP, RESERVED, INTERRUPT, STOPPED, CHANGE, RETRY, ARMOR, SHIELD,
        DAY, NIGHT, CANCEL, REENTER, DAWN, CHECK }
    private Stage stage = Stage.SPAWN;
    private int ticks, elapsed;
    private BlockPos bed;

    boolean tick(MinecraftServer server, Consumer<String> command) throws IOException {
        ticks++;
        check(++elapsed < 300, "Equipment timeout at " + stage);
        if (stage == Stage.SPAWN) {
            command.accept("spawn Atlas");
            stage = Stage.SETUP;
            return false;
        }
        var atlas = server.getPlayerList().getPlayerByName("AI.Atlas");
        if (atlas == null || stage == Stage.SETUP && !atlas.onGround()) return false;
        var inventory = atlas.getInventory();
        var level = server.overworld();
        check(atlas.containerMenu == atlas.inventoryMenu && atlas.containerMenu.getCarried().isEmpty(),
                "Equipment left a menu open or item on the cursor");
        switch (stage) {
            case SETUP -> {
                check(inventory.isEmpty(), "Expected empty spawn");
                var custom = new ItemStack(Items.NETHERITE_CHESTPLATE);
                custom.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved"));
                var worn = new ItemStack(Items.NETHERITE_LEGGINGS);
                worn.setDamageValue(10);
                inventory.setItem(9, custom);
                inventory.setItem(10, worn);
                inventory.setItem(Inventory.SLOT_OFFHAND, new ItemStack(Items.TORCH));
                inventory.setItem(5, new ItemStack(Items.SHIELD));
                command.accept("equip Atlas");
                stage = Stage.RESERVED;
            }
            case RESERVED -> {
                if (elapsed < 6) return false;
                check(atlas.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
                        && atlas.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                        && atlas.getOffhandItem().is(Items.TORCH), "Equipped custom or damaged item or displaced offhand");
                inventory.setItem(1, new ItemStack(Items.LEATHER_CHESTPLATE));
                inventory.setItem(15, new ItemStack(Items.DIAMOND_CHESTPLATE));
                inventory.setItem(16, new ItemStack(Items.IRON_LEGGINGS));
                inventory.setItem(17, new ItemStack(Items.IRON_HELMET));
                inventory.setItem(2, new ItemStack(Items.IRON_BOOTS));
                for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
                    if (inventory.getItem(slot).isEmpty()) inventory.setItem(slot, new ItemStack(Items.STONE));
                }
                check(inventory.getFreeSlot() == -1, "Expected full storage");
                command.accept("equip Atlas");
                stage = Stage.INTERRUPT;
            }
            case INTERRUPT -> {
                if (atlas.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) return false;
                check(atlas.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                        && inventory.getItem(15).isEmpty(), "Wrong chestplate or duplicated item");
                command.accept("stop Atlas");
                stage = Stage.STOPPED;
            }
            case STOPPED -> {
                if (elapsed < 6) return false;
                check(atlas.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
                        && inventory.getItem(16).is(Items.IRON_LEGGINGS), "Moved equipment after stop");
                command.accept("resume Atlas");
                command.accept("equip Atlas");
                stage = Stage.CHANGE;
            }
            case CHANGE -> {
                if (atlas.getItemBySlot(EquipmentSlot.LEGS).isEmpty()) return false;
                check(inventory.getItem(16).isEmpty(), "Leggings duplicated");
                // Simulate a competing inventory interaction before the next tick.
                inventory.setItem(17, new ItemStack(Items.DIAMOND_HELMET));
                stage = Stage.RETRY;
            }
            case RETRY -> {
                if (elapsed < 6) return false;
                check(atlas.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                        && atlas.getItemBySlot(EquipmentSlot.FEET).isEmpty()
                        && inventory.getItem(17).is(Items.DIAMOND_HELMET), "Continued after input change");
                command.accept("equip Atlas");
                stage = Stage.ARMOR;
            }
            case ARMOR -> {
                if (atlas.getItemBySlot(EquipmentSlot.FEET).isEmpty()) return false;
                check(atlas.getOffhandItem().is(Items.TORCH) && inventory.getItem(5).is(Items.SHIELD),
                        "Displaced offhand");
                inventory.setItem(15, new ItemStack(Items.NETHERITE_CHESTPLATE));
                inventory.setItem(16, inventory.getItem(Inventory.SLOT_OFFHAND));
                inventory.setItem(Inventory.SLOT_OFFHAND, ItemStack.EMPTY);
                command.accept("equip Atlas");
                stage = Stage.SHIELD;
            }
            case SHIELD -> {
                if (!atlas.getOffhandItem().is(Items.SHIELD)) return false;
                checkGear(atlas);
                check(inventory.getItem(2).isEmpty() && inventory.getItem(5).isEmpty()
                        && inventory.getItem(17).isEmpty(), "Duplicated gear");
                bed = atlas.blockPosition().east(2);
                placeBed(level);
                command.accept(sleep());
                stage = Stage.DAY;
            }
            case DAY -> {
                check(!atlas.isSleeping(), "Slept during the day");
                if (elapsed < 10) return false;
                // Set up night once. The next day must be reached by normal vanilla sleep.
                level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK)
                        .getOrThrow(WorldClocks.OVERWORLD), 14000L);
                stage = Stage.NIGHT;
            }
            case NIGHT -> {
                if (elapsed < 5) return false;
                command.accept(sleep());
                stage = Stage.CANCEL;
            }
            case CANCEL -> {
                if (!atlas.isSleeping()) return false;
                checkSleeping(atlas);
                command.accept("stop Atlas");
                stage = Stage.REENTER;
            }
            case REENTER -> {
                check(!atlas.isSleeping() && !level.getBlockState(bed.south()).getValue(BedBlock.OCCUPIED),
                        "Sleep cancellation left bed occupied");
                if (elapsed < 6 || !atlas.onGround()) return false;
                command.accept("resume Atlas");
                command.accept(sleep());
                stage = Stage.DAWN;
            }
            case DAWN -> {
                if (!atlas.isSleeping()) return false;
                checkSleeping(atlas);
                stage = Stage.CHECK;
            }
            case CHECK -> {
                if (atlas.isSleeping() || elapsed % 10 != 0) return false;
                check(level.getOverworldClockTime() >= 24_000 && level.getOverworldClockTime() < 25_000
                        && !level.getBlockState(bed.south()).getValue(BedBlock.OCCUPIED), "No vanilla dawn");
                checkGear(atlas);
                if (!eventsConfirmed()) return false;
                LoggerFactory.getLogger("olympus-test").info(
                        "EQUIPMENT armor=4 shield=1 stop=true inputChange=true sleepCancelled=true dawn={} ticks={}",
                        level.getOverworldClockTime(), ticks);
                return true;
            }
        }
        elapsed = 0;
        return false;
    }

    private static void checkGear(ServerPlayer atlas) {
        var inventory = atlas.getInventory();
        check(atlas.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                && atlas.getItemBySlot(EquipmentSlot.LEGS).is(Items.IRON_LEGGINGS)
                && atlas.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET)
                && atlas.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS)
                && atlas.getOffhandItem().is(Items.SHIELD), "Incorrect equipment");
        check(inventory.getItem(1).is(Items.LEATHER_CHESTPLATE)
                && inventory.getItem(9).has(DataComponents.CUSTOM_NAME)
                && inventory.getItem(10).getDamageValue() == 10
                && inventory.getItem(15).is(Items.NETHERITE_CHESTPLATE)
                && inventory.getItem(16).is(Items.TORCH), "Lost or replaced reserved gear");
    }

    private void placeBed(ServerLevel level) {
        var state = Blocks.BED.white().defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        level.setBlock(bed, state.setValue(BedBlock.PART, BedPart.FOOT), flags);
        level.setBlock(bed.south(), state.setValue(BedBlock.PART, BedPart.HEAD), flags);
    }

    private String sleep() { return "sleep Atlas " + bed.getX() + " " + bed.getY() + " " + bed.getZ(); }

    private void checkSleeping(ServerPlayer atlas) {
        check(atlas.getSleepingPos().filter(bed.south()::equals).isPresent()
                && atlas.level().getBlockState(bed.south()).getValue(BedBlock.OCCUPIED), "Wrong bed");
    }

    private static boolean eventsConfirmed() throws IOException {
        var events = JsonParser.parseString(Files.readString(Path.of("olympus-live.json"))).getAsJsonObject()
                .getAsJsonArray("events");
        var results = new HashSet<String>();
        for (var row : events) {
            var event = row.getAsJsonObject();
            if (event.get("agent").getAsString().equals("Atlas")) {
                results.add(event.get("status").getAsString() + " " + event.get("detail").getAsString());
            }
        }
        return results.containsAll(List.of("failed equip stopped after 0 items, no plain equipment for empty slots",
                "cancelled equipped 1/4 items", "failed equip stopped after 1 item, inventory changed",
                "succeeded equipped 2/2 items", "succeeded equipped 1 item", "failed cannot sleep now",
                "cancelled sleeping", "succeeded woke after sleep"));
    }
}
