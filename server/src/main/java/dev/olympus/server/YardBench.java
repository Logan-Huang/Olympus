package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** Replace a missing shared bench only on its surveyed, visibly empty spot.
 * A second carpenter waits through the first one's inventory clicks. */
final class YardBench extends JobSteps {
    private final Tasks tasks;
    private final BlockPos bench;
    private boolean milled, made, placed;
    private int waits;

    YardBench(Tasks tasks, BlockPos bench) {
        this.tasks = tasks;
        this.bench = bench;
    }

    static boolean missing(EntityPlayerMPFake p, BlockPos bench) {
        return !Place.occupied(p, bench) && Place.support(p, bench, false) != null
                && p.level().getBlockState(bench).isAir()
                && Workshop.visible(p, Blocks.CRAFTING_TABLE, at -> at.distSqr(bench) <= 16) == null;
    }

    @Override String name() { return "restoring the yard workbench"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (Protection.permits(p, bench) && Sight.sees(p, bench)
                && p.level().getBlockState(bench).is(Blocks.CRAFTING_TABLE)) return null;
        if (placed || !p.onGround() || !Farm.ready(p) || !missing(p, bench)) return fail("missing yard workbench");
        if (!tasks.claims().acquire(p, bench, this)) {
            if (++waits > 100) return fail("work space occupied");
            return new BuildRow.Settle();
        }
        if (Farm.slot(p, Items.CRAFTING_TABLE) >= 0) {
            // Place takes its own claim before the click.
            tasks.claims().release(this);
            placed = true;
            return tasks.place("crafting_table", bench);
        }
        var bag = MenuActions.inventory(p);
        if (!made && CraftPlan.prepare("crafting_table", 1, 2, bag).isPresent()) {
            made = true;
            return tasks.craft("crafting_table", 1);
        }
        if (!milled && !made && CraftPlan.prepare("planks", 1, 2, bag).isPresent()) {
            milled = true;
            return tasks.craft("planks", 1);
        }
        return fail("missing yard workbench");
    }

    @Override public void stop(EntityPlayerMPFake p) {
        super.stop(p);
        tasks.claims().release(this);
    }
}
