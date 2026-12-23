package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** Second, independent kit in the disposable supply scenario. One resident
 * has raw iron and no tools. Another puts loose rock in a shared chest. */
final class ShieldSupplyProbe {
    private final ArmorSupply planner = new ArmorSupply();
    private final MineTrail trail = new MineTrail();
    private Skill job;
    private BlockPos box;
    private int ticks;
    private boolean stocked;

    boolean tick(EntityPlayerMPFake donor, EntityPlayerMPFake wearer, Tasks tasks, Agent agent) {
        var pack = wearer.getInventory();
        if (++ticks == 1) {
            pack.clearContent();
            wearer.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            pack.add(new ItemStack(Items.RAW_IRON));
            pack.add(new ItemStack(Items.OAK_PLANKS, 14));
            pack.add(new ItemStack(Items.CRAFTING_TABLE));
            pack.add(new ItemStack(Items.COAL));
            pack.add(new ItemStack(Items.COBBLED_DEEPSLATE, 2));
            donor.getInventory().add(new ItemStack(Items.COBBLESTONE, 11));
            box = wearer.blockPosition().north(2);
            donor.level().setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
            if (!tasks.storage().placed(donor, box)) throw new AssertionError("No witness to shared chest");
            job = new AtBlock(tasks.claims(), box, new Transfer("cobblestone", 11, true, box, tasks.storage()).shared());
        }
        if (ticks > 1200) throw new AssertionError("Shield supply timeout");
        if (job == null) {
            var next = planner.plan(agent, wearer, tasks, trail, 0, 0, true);
            if (next == null) throw new AssertionError("No action with raw iron at tick " + ticks + " " + MenuActions.inventory(wearer));
            job = next.action();
            Olympus.LOG.info("SHIELD_SUPPLY tick={} action={}", ticks, job.detail());
        }
        var worker = stocked ? wearer : donor;
        var status = job.tick(worker);
        if (status == Skill.Outcome.RUNNING) return false;
        job.stop(worker);
        if (status != Skill.Outcome.SUCCESS) throw new AssertionError("Shield supply failed " + job.detail());
        job = null;
        stocked = true;
        if (!wearer.getOffhandItem().is(Items.SHIELD)) return false;
        var entry = tasks.storage().remembered(wearer, box);
        if (!tasks.storage().fresh(entry) || entry.credited().getOrDefault("cobblestone", 0) != 5
                || pack.countItem(Items.RAW_IRON) != 0 || pack.countItem(Items.IRON_INGOT) != 0
                || pack.countItem(Items.COBBLESTONE) + pack.countItem(Items.COBBLED_DEEPSLATE) != 0
                || pack.countItem(Items.OAK_PLANKS) > 8)
            throw new AssertionError("Incorrect furnace or shield debit " + entry);
        Olympus.LOG.info("SHIELD_SUPPLY equipped=true ore=1 carriedStone=2 withdrawn=6 credited=5 tick={}", ticks);
        return true;
    }
}
