package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

/** Disposable phase 32. Only the initial pack, injury and optional borrowed bench are fixtures. */
public final class WorkerBreadProbe {
    private final Agent worker = new Agent("Demeter", "Demeter");
    private final UUID id = UUID.randomUUID();
    private final BlockPos start = new BlockPos(32, -60, 0);
    private final boolean nearby;
    private int ticks, callbacks;
    private Tasks.Completion result;
    private boolean paid;

    public static WorkerBreadProbe select(String mode) {
        return switch (mode) {
            case "workerBread" -> new WorkerBreadProbe(false);
            case "workerBreadNearby" -> new WorkerBreadProbe(true);
            default -> null;
        };
    }

    private WorkerBreadProbe(boolean nearby) { this.nearby = nearby; }

    public boolean tick(ServerPlayer patient, ServerPlayer helper, Consumer<String> command) {
        var p = (EntityPlayerMPFake) patient;
        var tasks = StockProbe.tasks();
        var level = p.level();
        var bag = p.getInventory();
        if (++ticks == 1) {
            check(level.getSeed() == 20261217L && bag.isEmpty() && helper.getInventory().isEmpty(),
                    "Use the empty phase 32 flat fixture");
            command.accept("mode Hermes manual");
            command.accept("mode Demeter manual");
            level.getServer().tickRateManager().setTickRate(100);
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            if (nearby) level.setBlockAndUpdate(start.east(), Blocks.CRAFTING_TABLE.defaultBlockState());
        }
        if (ticks < 10) return false;
        if (ticks == 10) {
            check(!tasks.busy(worker) && p.blockPosition().equals(start), "Expected an idle worker on the flat");
            load(p, tasks);
            var meal = tasks.village.workerMeal(worker, p, tasks);
            check(meal instanceof WorkerBread, "Missed local loaf in a full pack");
            tasks.start(worker, p, id, meal, end -> {
                callbacks++;
                result = end;
                // Capture the receipt before the next survival tick can eat the loaf.
                paid = p.containerMenu == p.inventoryMenu && bag.countItem(Items.WHEAT) == 0
                        && bag.countItem(Items.BREAD) == 1 && bag.countItem(Items.CRAFTING_TABLE) == 1;
            });
        }
        if (ticks > 500) throw new AssertionError("Worker meal timeout " + tasks.state(worker) + " " + result
                + " food=" + p.getFoodData().getFoodLevel() + " bread=" + bag.countItem(Items.BREAD));
        if (result == null) return false;
        check(callbacks == 1 && result.id().equals(id) && result.agent().equals(worker)
                && result.status().equals("succeeded") && paid, "Missing paid loaf or bench " + result);
        var stats = p.getStats();
        if (stats.getValue(Stats.ITEM_USED, Items.BREAD) == 0) return false;
        check(stats.getValue(Stats.ITEM_CRAFTED, Items.BREAD) == 1 && stats.getValue(Stats.ITEM_USED, Items.BREAD) == 1
                && bag.countItem(Items.BREAD) == 0 && p.getFoodData().getFoodLevel() > 9, "Missing meal");
        int placements = nearby ? 0 : 1;
        check(stats.getValue(Stats.ITEM_USED, Items.CRAFTING_TABLE) == placements
                && stats.getValue(Stats.BLOCK_MINED, Blocks.CRAFTING_TABLE) == placements
                && (!nearby || level.getBlockState(start.east()).is(Blocks.CRAFTING_TABLE)), "Wrong bench handling");
        check(bag.countItem(Items.SPRUCE_LOG) == 6 && bag.countItem(Items.WHEAT_SEEDS) == 6
                && bag.countItem(Items.STONE_AXE) == 1 && bag.countItem(Items.DIORITE) == 31 * 64
                && p.getOffhandItem().is(Items.SHIELD), "Worker cargo changed");
        Olympus.LOG.info("WORKER_BREAD ticks={} nearby={} wheat=3 crafted=1 tables=1 eaten=1 food={}",
                ticks, nearby, p.getFoodData().getFoodLevel());
        return true;
    }

    private void load(EntityPlayerMPFake p, Tasks tasks) {
        p.setHealth(11.06f);
        p.getFoodData().setFoodLevel(9);
        p.getFoodData().setSaturation(0);
        p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        var bag = p.getInventory();
        bag.setItem(0, new ItemStack(Items.STONE_AXE));
        bag.setItem(1, new ItemStack(Items.WHEAT, 3));
        bag.setItem(2, new ItemStack(Items.WHEAT_SEEDS, 6));
        bag.setItem(3, new ItemStack(Items.CRAFTING_TABLE));
        bag.setItem(4, new ItemStack(Items.SPRUCE_LOG, 6));
        for (int i = 5; i < 36; i++) bag.setItem(i, new ItemStack(Items.DIORITE, 64));
        check(bag.getFreeSlot() < 0, "Missing full work pack");
        // The same three wheat must be unavailable while marked as special.
        bag.getItem(1).set(DataComponents.CUSTOM_NAME, Component.literal("Reserved"));
        check(tasks.village.workerMeal(worker, p, tasks) == null, "Offered renamed wheat for baking");
        bag.getItem(1).remove(DataComponents.CUSTOM_NAME);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
