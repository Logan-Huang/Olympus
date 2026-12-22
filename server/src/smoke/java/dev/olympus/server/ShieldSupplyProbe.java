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
    private int delivery;

    boolean tick(EntityPlayerMPFake donor, EntityPlayerMPFake wearer, Tasks tasks, Agent agent) {
        if (delivery > 0) return deliver(donor, wearer, tasks);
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
        delivery = 1;
        return false;
    }

    /** A miner with pick and shield owns two raw iron. The builder has three logs and neither shield nor iron. */
    private boolean deliver(EntityPlayerMPFake miner, EntityPlayerMPFake builder, Tasks tasks) {
        var ore = miner.getInventory();
        var wood = builder.getInventory();
        if (delivery == 1) {
            ore.clearContent();
            wood.clearContent();
            builder.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            miner.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            ore.add(new ItemStack(Items.IRON_PICKAXE));
            ore.add(new ItemStack(Items.RAW_IRON, 2));
            ore.add(new ItemStack(Items.COAL));
            ore.add(new ItemStack(Items.FURNACE));
            wood.add(new ItemStack(Items.OAK_LOG, 3));
            stocked = false;
            // The first kit's furnace still burns. A miner leaves a lit one to its owner.
            for (var at : BlockPos.betweenClosed(miner.blockPosition().offset(-8, -1, -8), miner.blockPosition().offset(8, 3, 8)))
                if (miner.level().getBlockState(at).is(Blocks.FURNACE)) miner.level().setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        }
        if (++delivery > 3000) throw new AssertionError("Crew shield timeout " + (job == null ? "" : job.detail()));
        if (job == null) {
            var hands = new Agent("Hephaestus", "Hephaestus");
            tasks.crew = () -> java.util.List.of(builder);
            var next = stocked ? null : ShieldRun.plan(hands, miner, tasks, net.minecraft.core.Direction.NORTH, trail, true, 0);
            job = next != null ? next.action() : stocked ? ShieldKit.plan(tasks, builder) : null;
            if (job == null) throw new AssertionError("No crew shield action, miner " + MenuActions.inventory(miner)
                    + " builder " + MenuActions.inventory(builder));
            Olympus.LOG.info("CREW_SHIELD tick={} action={}", delivery, job.detail());
        }
        var worker = stocked ? builder : miner;
        if (delivery % 200 == 0) Olympus.LOG.info("CREW_SHIELD tick={} miner={} builder={} toss={} task={}", delivery, miner.position(),
                builder.position(), Sight.clearToss(miner, HandOver.aim(miner, builder)), job.detail());
        var status = job.tick(worker);
        if (status == Skill.Outcome.RUNNING) return false;
        job.stop(worker);
        if (status != Skill.Outcome.SUCCESS) throw new AssertionError("Crew shield failed " + job.detail());
        job = null;
        tasks.crew = java.util.List::of;
        if (!stocked) {
            stocked = wood.countItem(Items.IRON_INGOT) == 1;
            return false;
        }
        if (!builder.getOffhandItem().is(Items.SHIELD) || wood.countItem(Items.IRON_INGOT) != 0
                || ore.countItem(Items.RAW_IRON) != 1 || ore.countItem(Items.IRON_INGOT) != 0
                || !miner.getOffhandItem().is(Items.SHIELD)
                || wood.countItem(Items.OAK_LOG) * 4 + wood.countItem(Items.OAK_PLANKS)
                    + 4 * wood.countItem(Items.CRAFTING_TABLE) > 6)
            throw new AssertionError("Incorrect crew shield debit, miner " + MenuActions.inventory(miner)
                    + " builder " + MenuActions.inventory(builder));
        Olympus.LOG.info("CREW_SHIELD equipped=true thrown=1 kept=1 tick={}", delivery);
        return true;
    }
}
