package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A disposable clearing, two split seed packets and one harvest in the baker's pack. */
final class PantryProbe {
    private final Agent miner = new Agent("Hades", "Hades"), grower = new Agent("Demeter", "Demeter");
    private final KitchenGarden garden = new KitchenGarden();
    private final Hunt.Supplies supplies = new Hunt.Supplies();
    private final BlockPos start = new BlockPos(12, 72, 12);
    private final boolean leaf = "leaf".equals(System.getProperty("olympus.test.mineBay"));
    private final boolean planter = "planter".equals(System.getProperty("olympus.test.mineBay"));
    private Skill job;
    private int stage, ticks;
    private boolean bankMiss, dried;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            command.accept("spawn Demeter");
            server.tickRateManager().setTickRate(150);
            return false;
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(miner.id());
        var d = (EntityPlayerMPFake) server.getPlayerList().getPlayer(grower.id());
        if (p == null || d == null) return false;
        if (stage == 0) {
            command.accept("mode Demeter manual");
            for (var cell : BlockPos.betweenClosed(start.offset(-9,-1,-9),start.offset(9,-1,9)))
                level.setBlock(cell, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(start), 0, 0);
            p.connection.resetPosition();
            d.snapTo(Vec3.atBottomCenterOf(start.east(4)), 0, 0);
            d.connection.resetPosition();
            p.getInventory().add(new ItemStack(Items.CHEST));
            p.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
            p.getInventory().add(new ItemStack(Items.WHEAT_SEEDS, 4));
            d.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
            d.getInventory().add(new ItemStack(Items.WHEAT_SEEDS, 3));
            d.getInventory().add(new ItemStack(Items.WHEAT, 24));
            d.getInventory().add(new ItemStack(Items.WOODEN_HOE));
            d.getInventory().add(new ItemStack(Items.WOODEN_SHOVEL));
            d.getInventory().add(new ItemStack(Items.OAK_SLAB, 6));
            d.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            stage = 1;
            return false;
        }
        var tasks = StockProbe.tasks();
        var actor = stage <= 3 || stage == 6 ? p : d;
        if (ticks > 4000 || !actor.isAlive())
            throw new AssertionError("Pantry stalled at stage " + stage + " job=" + (job == null ? "none" : job.detail())
                    + " pack=" + MenuActions.inventory(actor) + " ledger=" + tasks.storage().entries());
        if (job == null) {
            if (!actor.onGround()) return false;
            if (stage == 1) {
                if (supplies.choose(miner,p,tasks,tasks.settlement,false) != null)
                    throw new AssertionError("Delayed the miner for nonexistent food");
                job = tasks.place("chest", start.east(2));
            } else if (stage == 2) job = new StockCheck(tasks.storage(), start.east(2));
            else if (stage == 3 || stage == 5 || stage == 6) {
                var choice = supplies.choose(actor == p ? miner : grower, actor, tasks, tasks.settlement, false);
                if (choice == null) return false;
                job = choice.action();
            } else {
                job = garden.plan(grower, d, tasks, 0).action();
                if (job == null) return false;
            }
        }
        var result = job.tick(actor);
        if (leaf && stage == 8 && !dried && result == Skill.Outcome.RUNNING) {
            // Exercise the normal unwatered farmland tick immediately before sowing.
            for (var soil : BlockPos.betweenClosed(start.offset(3,-1,-3), start.offset(5,-1,3))) {
                var state = level.getBlockState(soil);
                if (!state.is(Blocks.FARMLAND) || !level.getBlockState(soil.above()).isAir()) continue;
                state.randomTick(level, soil.immutable(), level.getRandom());
                dried = level.getBlockState(soil).is(Blocks.DIRT);
                break;
            }
        }
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(actor);
        Olympus.LOG.info("PANTRY_STEP tick={} stage={} action={} result={}",ticks,stage,job.detail(),result);
        if (stage == 8 && !bankMiss && result == Skill.Outcome.FAILED && job.detail().contains("no open 5x5 bank")) {
            bankMiss = true;
            job = null;
            return false;
        }
        if (result != Skill.Outcome.SUCCESS || !Farm.ready(actor)) throw new AssertionError("Stage " + stage + " " + job.detail());
        job = null;
        var credits = tasks.storage().entries().getFirst().credited();
        int bread = d.getInventory().countItem(Items.BREAD);
        if (stage == 3 && credits.getOrDefault("wheat_seeds", 0) != 4
                || stage == 4 && (bread != 8 || d.getInventory().countItem(Items.WHEAT) != 0)
                || stage == 5 && (bread != 2 || credits.getOrDefault("bread", 0) != 6)
                || stage == 6 && (p.getInventory().countItem(Items.BREAD) != 6 || credits.containsKey("bread"))
                || stage == 7 && (RiversideGarden.seeds(d) != 7 || !credits.isEmpty())
                || stage == 8 && (!bankMiss || !garden.rainFed() || garden.sown().size() != 6 || RiversideGarden.seeds(d) != 1))
            throw new AssertionError("Pantry mismatch stage " + stage + " bread=" + bread + " ledger=" + credits);
        if (stage == 7 && leaf) {
            // Cover each possible terrace next to the chest while leaving room for a table.
            for (var at : BlockPos.betweenClosed(start.offset(3,0,-3),start.offset(5,0,3)))
                level.setBlockAndUpdate(at, Blocks.LEAF_LITTER.defaultBlockState());
        }
        // Supply fertilizer after the dry-site check so bones cannot select the terrace.
        if (stage == 8) d.getInventory().add(new ItemStack(Items.BONE, 12));
        if (stage == 8 && planter) {
            d.snapTo(Vec3.atBottomCenterOf(start.south(7)), 0, 0);
            d.connection.resetPosition();
        }
        if (stage < 9) { stage++; return false; }
        if (planter && bread != 3) throw new AssertionError("Interrupted the return before baking");
        if (bread == 2) return false;
        if (bread != 3 || !d.getOffhandItem().is(Items.SHIELD) || d.isShiftKeyDown()
                || leaf && (!dried || d.getStats().getValue(Stats.BLOCK_MINED, Blocks.LEAF_LITTER) != 9)
                || d.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_SHOVEL) != (leaf ? 12 : 3)
                || d.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE) < (leaf ? 7 : 6)
                || d.getStats().getValue(Stats.ITEM_CRAFTED, Items.BREAD) != 9
                || d.getStats().getValue(Stats.BLOCK_MINED, Blocks.WHEAT) < 3 || !garden.sown().stream()
                .allMatch(plot -> level.getBlockState(plot).is(Blocks.WHEAT)))
            throw new AssertionError("Harvest or replant mismatch: litter=" + d.getStats().getValue(Stats.BLOCK_MINED, Blocks.LEAF_LITTER)
                    + " shovel=" + d.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_SHOVEL));
        Olympus.LOG.info("PANTRY_OK ticks={} seeds=4+3 planted=6 bread=9 packed=6 retained=3 cleared={} hoe={}", ticks,
                d.getStats().getValue(Stats.BLOCK_MINED, Blocks.LEAF_LITTER), d.getStats().getValue(Stats.ITEM_USED, Items.WOODEN_HOE));
        return true;
    }
}
