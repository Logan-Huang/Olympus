package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/** No grass tufts or loose seeds are supplied. Vanilla decides whether a cut drops seeds. */
final class SeedPatchProbe {
    private final Agent worker = new Agent("Demeter", "Demeter");
    private final KitchenGarden garden = new KitchenGarden();
    private final BlockPos spot = new BlockPos(12,72,12);
    private Skill job;
    private int ticks, misses;
    private boolean applied, started;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            command.accept("spawn Demeter");
            server.tickRateManager().setTickRate(160);
            return false;
        }
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayer(worker.id());
        if (p == null) return false;
        var bag = p.getInventory();
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        if (!started) {
            started = true;
            command.accept("mode Demeter manual");
            for (var ground : BlockPos.betweenClosed(spot.offset(-12,-1,-12),spot.offset(12,-1,12)))
                level.setBlock(ground, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(spot), 0, 0);
            p.connection.resetPosition();
            bag.add(new ItemStack(Items.BONE));
            bag.add(new ItemStack(Items.WOODEN_HOE));
            bag.add(new ItemStack(Items.WOODEN_SHOVEL));
            return false;
        }
        if (ticks > 1800) throw new AssertionError("Patch stalled, misses=" + misses + " used=" + applied);
        if (job == null) {
            if (!p.onGround()) return false;
            if (misses == 3 && !applied) {
                var saved = Protection.areas();
                try {
                    // Outside direct reach but inside the potential growth radius.
                    Protection.configure(List.of(new ProtectedArea(level.dimension().identifier().toString(),17,72,12,17,72,12)));
                    if (SeedPatch.find(p, tasks) != null) throw new AssertionError("Ignored a nearby protected cell");
                } finally {
                    Protection.configure(saved);
                }
            }
            job = garden.plan(worker, p, tasks, 0).action();
            if (job == null) return false;
        }
        var result = job.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (job instanceof SeedPatch) {
            if (result != Skill.Outcome.SUCCESS || misses != 3 || applied || bag.countItem(Items.BONE) != 0
                    || bag.countItem(Items.BONE_MEAL) != 2 || p.getStats().getValue(Stats.ITEM_CRAFTED, Items.BONE_MEAL) != 3
                    || p.getStats().getValue(Stats.ITEM_USED, Items.BONE_MEAL) != 1)
                throw new AssertionError("Fertilizer mismatch " + job.detail());
            applied = true;
        } else if (!applied) {
            if (result != Skill.Outcome.FAILED || ++misses > 3 || !job.detail().contains("no more reachable grass"))
                throw new AssertionError("Expected an empty search, got " + job.detail());
        } else {
            int cuts = p.getStats().getValue(Stats.BLOCK_MINED,Blocks.SHORT_GRASS)
                    + p.getStats().getValue(Stats.BLOCK_MINED,Blocks.TALL_GRASS);
            int seeds = RiversideGarden.seeds(p);
            if (cuts > 0) {
                if (seeds != p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.WHEAT_SEEDS))
                    throw new AssertionError("Seed count differs from pickups");
                Olympus.LOG.info("SEED_PATCH ticks={} empty=3 meal=1 cuts={} seeds={}", ticks, cuts, seeds);
                return true;
            }
        }
        job = null;
        return false;
    }
}
