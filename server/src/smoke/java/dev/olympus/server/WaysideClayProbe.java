package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/** Phase 25, disposable flat route. The scout learns of both beds only by sight. */
final class WaysideClayProbe {
    private Wayside stops;
    private BlockPos first, second, missed, collected;
    private boolean withdrawn, left;
    private int clayBefore, timberBefore, pickedBefore;

    void start(Tasks tasks, EntityPlayerMPFake p, MaterialTrip trip, BlockPos home, int distance) {
        if (distance < 352 || p.getInventory().countItem(Items.CLAY_BALL) != 0)
            throw new AssertionError("Use materialRoute >= 352 and an empty clay pack");
        clayBefore = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY);
        timberBefore = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MANGROVE_LOG);
        pickedBefore = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.MANGROVE_LOG);
        first = home.relative(trip.heading(), 164).below();
        second = home.relative(trip.heading(), 220).below();
        strip(p, first, trip.heading(), true);
        strip(p, second, trip.heading(), true);
        stops = new Wayside(tasks.claims(), List.of(new WayWant("clay_ball", 4)),
                home.offset(-2, 0, -2), home.offset(2, 3, 2));
        trip.also(stops);
    }

    private static void strip(EntityPlayerMPFake p, BlockPos start, Direction along, boolean clay) {
        var state = (clay ? Blocks.CLAY : Blocks.DIRT).defaultBlockState();
        for (int side = -32; side <= 32; side++) for (int depth = 0; depth < 4; depth++)
            p.level().setBlock(start.relative(along.getClockWise(), side).relative(along, depth), state, 2);
    }

    void observe(EntityPlayerMPFake p, MaterialTrip trip) {
        if (collected != null) return;
        var feet = p.blockPosition();
        if (!withdrawn) {
            if (!trip.detail().equals("taking clay_ball along")) return;
            // Simulate depletion after selection, before the scout's own cut recheck. No drops.
            strip(p, first, trip.heading(), false);
            withdrawn = true;
        } else if (missed == null) {
            if (stops.wanted("clay_ball", feet) != 0) return;
            if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY) != clayBefore)
                throw new AssertionError("First clay stop was not empty");
            missed = feet.immutable();
            // Other exposed faces on this bank must not immediately capture the same scout.
            strip(p, first, trip.heading(), true);
        } else if (!left && feet.atY(missed.getY()).distSqr(missed) >= 20 * 20) {
            if (stops.wanted("clay_ball", feet) != 4) throw new AssertionError("Unpaid clay demand lost");
            strip(p, first, trip.heading(), false);
            left = true;
        }
        if (p.getInventory().countItem(Items.CLAY_BALL) > 0) {
            var forward = trip.heading();
            int offset = (feet.getX() - second.getX()) * forward.getStepX()
                    + (feet.getZ() - second.getZ()) * forward.getStepZ();
            if (!left || offset < -6 || offset > 9 || trip.homebound()
                    || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MANGROVE_LOG) != timberBefore)
                throw new AssertionError("Clay was not collected at the second bed before the tree: " + feet);
            collected = feet.immutable();
        }
    }

    void verify(EntityPlayerMPFake p, int logs) {
        int clay = p.getInventory().countItem(Items.CLAY_BALL);
        int clayCut = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.CLAY) - clayBefore;
        int cut = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MANGROVE_LOG) - timberBefore;
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.MANGROVE_LOG) - pickedBefore;
        if (missed == null || collected == null || clayCut != 1 || clay != 4 || cut < logs || picked < logs)
            throw new AssertionError("Wayside failed, miss=" + missed + " pickup=" + collected
                    + " clayCut=" + clayCut + " clay=" + clay + " cut=" + cut + " picked=" + picked + " logs=" + logs);
        Olympus.LOG.info("WAYSIDE_CLAY miss={} pickup={} clayCut={} clay={} cut={} picked={} logs={}",
                missed, collected, clayCut, clay, cut, picked, logs);
    }
}
