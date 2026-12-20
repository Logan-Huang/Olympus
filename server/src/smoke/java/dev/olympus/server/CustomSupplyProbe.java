package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Disposable phase 64, initiated with -Dolympus.test.verifyCustomSupply=true on the test server. */
public final class CustomSupplyProbe {
    private record Bill(String item, int required) {}
    private static final List<Bill> BILLS = List.of(
            new Bill("spruce_planks", 8), new Bill("spruce_fence", 3), new Bill("spruce_door", 3),
            new Bill("spruce_stairs", 4), new Bill("spruce_slab", 6), new Bill("glass_pane", 16),
            new Bill("cobblestone_stairs", 4), new Bill("cobblestone_slab", 6), new Bill("stone_bricks", 4),
            new Bill("furnace", 1), new Bill("barrel", 1), new Bill("chest", 1), new Bill("torch", 4),
            new Bill("ladder", 3), new Bill("white_bed", 1));
    private final Agent agent = new Agent("Atlas", "Atlas");
    private final Tasks tasks = StockProbe.tasks();
    private int ticks, index, attempts;
    private Skill step;

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var bag = p.getInventory();
        if (++ticks > 4000) throw new AssertionError("Timed out on " + BILLS.get(index));
        if (ticks == 1) {
            p.level().getServer().tickRateManager().setTickRate(100);
            p.level().setBlockAndUpdate(p.blockPosition().south(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            p.level().setBlockAndUpdate(p.blockPosition().north(2), Blocks.FURNACE.defaultBlockState());
            bag.add(new ItemStack(Items.OAK_PLANKS, 32));
            bag.add(new ItemStack(Items.SPRUCE_LOG, 16));
            bag.add(new ItemStack(Items.COBBLESTONE, 32));
            bag.add(new ItemStack(Items.GLASS, 6));
            bag.add(new ItemStack(Items.COAL, 2));
            bag.add(new ItemStack(Blocks.WOOL.red().asItem(), 3));
            bag.add(new ItemStack(Blocks.WOOL.white().asItem(), 2));
            bag.add(new ItemStack(Items.STRING, 4));
            if (CustomSupply.fetch(tasks, agent, p, "tnt", 1, 0) != null) throw new AssertionError("Unsafe order");
        }
        var bill = BILLS.get(index);
        if (step == null) {
            int n = MenuActions.inventory(p).stream().filter(s -> s.id().equals(bill.item))
                    .mapToInt(CraftPlan.Stack::count).sum();
            if (n >= bill.required) {
                attempts = 0;
                if (++index != BILLS.size()) return false;
                if (bag.countItem(Items.COBBLESTONE) != 11 || bag.countItem(Items.GLASS) != 0
                        || bag.countItem(Items.SPRUCE_LOG) > 11 || bag.countItem(Items.STRING) != 0
                        || bag.countItem(Blocks.WOOL.red().asItem()) != 3)
                    throw new AssertionError("Missing material deductions " + MenuActions.inventory(p));
                restoreArchive();
                LoggerFactory.getLogger("olympus-test").info("CUSTOM_SUPPLY paid={} ticks={} smelted=4 archive=restored", index, ticks);
                return true;
            }
            step = CustomSupply.fetch(tasks, agent, p, bill.item, bill.required, attempts++);
            if (step == null) throw new AssertionError("Stalled on " + bill + " pack " + MenuActions.inventory(p));
        }
        var outcome = step.tick(p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        step.stop(p);
        if (outcome != Skill.Outcome.SUCCESS)
            throw new AssertionError("Failed " + bill + " " + step.detail() + " pack " + MenuActions.inventory(p));
        step = null;
        return false;
    }

    // This test-only file is separate from the live ProjectJournal created by the scenario.
    private static void restoreArchive() {
        var file = java.nio.file.Path.of("custom-supply-receipts.json");
        var plan = CustomHouse.create("tidewest", 64, 64, "spruce", null, Protocol.StudioDecor.from(4));
        var origin = new BlockPos(-47, 65, 31);
        var receipts = plan.order().subList(0, 97);
        try (var archive = new CustomArchive(file)) {
            if (!archive.check(plan, origin).isEmpty()) throw new AssertionError("Fresh receipt file expected");
            archive.record(plan, origin, receipts.subList(0, 32));
            archive.record(plan, origin, receipts);
        }
        try (var archive = new CustomArchive(file)) {
            var restored = CustomHouse.create("tidewest", 64, 64, "spruce", null, Protocol.StudioDecor.from(4));
            if (!archive.check(restored, origin).equals(receipts))
                throw new AssertionError("Out-of-order or lost custom house receipts");
            for (var cell : restored.cells())
                if (!archive.reserved(origin.getX()+cell.x(), origin.getY()+cell.y(), origin.getZ()+cell.z()))
                    throw new AssertionError("Unprotected custom cell " + cell);
        }
    }
}
