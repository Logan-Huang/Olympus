package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;

/** Disposable SiteLab. Both patients start packed and hungry. Only their log reserves differ. */
public final class RecoveryPackProbe implements SiteLab {
    private final Patient worker = new Patient("Daedalus", 5);
    private final Patient control = new Patient("Ares", 2);
    private final List<Agent> crew = List.of(worker.agent, control.agent);
    private Tasks tasks;
    private int ticks = -1;

    @Override public int limit() { return 1400; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (ticks < 0) {
            for (var a : crew) command.accept("spawn " + a.alias());
            ticks = 0;
            return false;
        }
        if (ticks == 0) {
            if (!SiteStage.here(server, crew)) return false;
            tasks = StockProbe.tasks();
            check(server.overworld().getSeed() == 20261217L && tasks.storage().entries().isEmpty()
                    && tasks.claims().sites().isEmpty() && tasks.settlement.completed().isEmpty(), "Expected fresh SiteLab");
            server.tickRateManager().setTickRate(100);
            for (var a : crew) command.accept("mode " + a.alias() + " manual");
            worker.stage(server, 40);
            control.stage(server, -40);
        }
        if (++ticks <= 10) return false;
        int elapsed = ticks - 10;
        worker.run(tasks, elapsed);
        control.run(tasks, elapsed);
        if (elapsed > 1000) throw new AssertionError("No paid merge " + worker.search.detail()
                + " crafted=" + worker.crafted() + " control=" + control.search.detail());
        // Wait past the second retry for both residents, including several ticks
        // after the completed craft. A slot briefly opens while the grid is full.
        if (elapsed < 700 || worker.finished == 0 || elapsed < worker.finished + 20) return false;
        check(worker.waited && control.waited && worker.firstBatch, "Missing search or first batch");
        worker.search.stop(worker.p);
        control.search.stop(control.p);
        worker.verify(true);
        control.verify(false);
        check(tasks.storage().entries().isEmpty(), "Unexpected cargo deposit");
        Olympus.LOG.info("LAB_RESULT scene=recoveryPack ticks={} paidAt={} boards=4 sticks=9 logs=5 free=1 controlFree=0 food=0",
                elapsed, worker.finished);
        return true;
    }

    private static final class Patient {
        final Agent agent;
        final int logs;
        final RecoverySearch search = new RecoverySearch();
        EntityPlayerMPFake p;
        ItemStack[] before;
        boolean waited, firstBatch;
        int finished;

        Patient(String name, int logs) {
            agent = new Agent(name, name);
            this.logs = logs;
        }

        void stage(MinecraftServer server, int x) {
            p = SiteStage.player(server, agent);
            var bag = p.getInventory();
            check(bag.isEmpty() && crafted() == 0, "Expected fresh resident");
            var start = new BlockPos(x, 67, 8);
            for (var pos : BlockPos.betweenClosed(start.offset(-4,-1,-4), start.offset(4,-1,4)))
                p.level().setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
            SiteStage.put(p, start);
            var pack = new ItemStack[] {
                    new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLED_DEEPSLATE,25), new ItemStack(SiteStage.state("white_wool").getBlock(),2),
                    new ItemStack(Items.LEATHER,2), new ItemStack(Items.BIRCH_LOG,logs), new ItemStack(Items.DIAMOND_AXE),
                    new ItemStack(Items.COBBLED_DEEPSLATE_STAIRS,15), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.PHANTOM_MEMBRANE,18),
                    new ItemStack(Items.LAPIS_LAZULI,52), new ItemStack(Items.IRON_BOOTS), new ItemStack(Items.STRING,7),
                    new ItemStack(Items.BIRCH_SAPLING,6), new ItemStack(Items.COBBLED_DEEPSLATE,55), new ItemStack(Items.COAL,7),
                    new ItemStack(Items.COBBLESTONE_SLAB,12), new ItemStack(Items.STICK), new ItemStack(Items.BIRCH_PLANKS,4),
                    new ItemStack(Items.DIAMOND_SHOVEL), new ItemStack(Items.BOW), new ItemStack(Items.FLINT,11),
                    new ItemStack(SiteStage.state("gray_wool").getBlock()), new ItemStack(Items.RAW_COPPER,18), new ItemStack(Items.SPIDER_EYE),
                    new ItemStack(Items.EGG,2), new ItemStack(Items.DIRT,13), new ItemStack(Items.OAK_SAPLING,10),
                    new ItemStack(Items.BONE,3), new ItemStack(Items.REDSTONE,51), new ItemStack(Items.FURNACE,3),
                    new ItemStack(Items.COBBLESTONE,24), new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND,15),
                    new ItemStack(Items.CRAFTING_TABLE), new ItemStack(Items.STONE_PICKAXE), new ItemStack(Items.COBBLESTONE_STAIRS,4)
            };
            for (int i = 0; i < pack.length; i++) bag.setItem(i, pack[i]);
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
            p.getFoodData().setFoodLevel(0);
            p.getFoodData().setSaturation(0);
            p.setHealth(7.035f);
            before = new ItemStack[bag.getContainerSize()];
            for (int i = 0; i < before.length; i++) before[i] = bag.getItem(i).copy();
            verify(false);
        }

        int crafted() { return p.getStats().getValue(Stats.ITEM_CRAFTED, Items.STICK); }

        void run(Tasks tasks, int elapsed) {
            check(p.isAlive() && p.onGround() && !tasks.busy(agent) && p.getFoodData().getFoodLevel() == 0,
                    "Unexpected work, movement or meal for " + agent.alias());
            // Manual mode leaves exactly one search driving this patient's inputs.
            search.tick(p, tasks, tasks.settlement, false, elapsed, elapsed, agent, () -> null);
            waited |= search.detail().contains("waiting for space for a ration");
            check(p.containerMenu == p.inventoryMenu, "Unexpected workstation");
            if (logs == 2 || elapsed <= 400) {
                verify(false);
            } else if (crafted() == 4) {
                firstBatch = true;
            } else if (crafted() == 8) {
                if (finished == 0) finished = elapsed;
                verify(true);
            }
        }

        void verify(boolean paid) {
            var bag = p.getInventory();
            var menu = p.inventoryMenu;
            check(p.containerMenu == menu && menu.getGridWidth() == 2 && menu.getCarried().isEmpty()
                    && !menu.getResultSlot().hasItem() && menu.getInputGridSlots().stream().noneMatch(s -> s.hasItem()),
                    "Unexpected items in the crafting menu");
            for (int i = 0; i < before.length; i++) {
                if (paid && (i == 16 || i == 17)) continue;
                if (!ItemStack.matches(before[i], bag.getItem(i))) throw new AssertionError(agent.alias() + " changed slot " + i);
            }
            check(bag.getFreeSlot() == (paid ? 17 : -1) && crafted() == (paid ? 8 : 0)
                    && bag.countItem(Items.BIRCH_PLANKS) == (paid ? 0 : 4) && bag.countItem(Items.STICK) == (paid ? 9 : 1)
                    && bag.countItem(Items.BIRCH_LOG) == logs && p.getOffhandItem().is(Items.SHIELD), "Unbalanced " + agent.alias());
        }
    }
}
