package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Phase 25. The same scout must fell the distant tree, resume the trip and walk past departure to the house. */
final class TimberDeliveryProbe {
    private SchematicBuild site;
    private BlockPos floor;
    private UUID checkpoint;
    private int pauses, resumed, carried;

    MaterialTrip start(Tasks tasks, Agent miner, EntityPlayerMPFake p, BlockPos departure) {
        if (p.getInventory().countItem(Items.SPRUCE_LOG) != 0) throw new AssertionError("Expected an empty spruce pack");
        // Keep the entire climb clear of the protected ceiling over spawn.
        floor = departure.north(128).above(13);
        var corner = floor.offset(-18, -14, -14);
        int area = 37 * 29;
        var cells = new short[area * 15];
        Arrays.fill(cells, 13 * area, 14 * area, (short) 1);
        Arrays.fill(cells, 14 * area + 37 + 16, 14 * area + 37 + 20, (short) 2);
        var model = new SchematicFile.Model("schem", 37, 15, 29,
                List.of("minecraft:air", "minecraft:stone_bricks", "minecraft:spruce_log"),
                cells, area + 4, 0, 0, 0, 1).withSections(null, 13);
        var plan = SchematicPlan.analyze("Studio-Site-delivery.schem", model, List.of(), Map.of());
        site = new SchematicBuild(plan, corner, List.of(miner), tasks, null, List.of(), null);
        tasks.claims().reserveYard(site, site.area());
        // Two treads per rise. Build only the stone terrace, leaving the four logs unpaid.
        for (int z = -14; z <= 40; z++) {
            int rise = 13 - Math.max(0, z - 14) / 2;
            for (int x = -18; x <= 18; x++) {
                var base = floor.offset(x, -13, z);
                if ((z + 14) % 16 == 0 || z == 40) p.level().getChunkAt(base);
                for (int y = 0; y < rise; y++) p.level().setBlock(base.above(y), Blocks.STONE_BRICKS.defaultBlockState(), 2);
            }
        }
        int occupied = 15 ^ (1 << Direction.SOUTH.get2DDataValue());
        return MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 4, corner, corner.offset(37, 17, 29), occupied);
    }

    void interrupt(Tasks tasks, Agent miner, EntityPlayerMPFake p, MaterialTrip trip, BlockPos departure, int distance) {
        if (!trip.homebound() || !p.onGround()) return;
        int logs = p.getInventory().countItem(Items.SPRUCE_LOG);
        if (pauses > 0 && (!tasks.current(miner, checkpoint) || logs != carried))
            throw new AssertionError("Lost the trip or its spruce after retreat at " + p.blockPosition());
        if (!tasks.assigned(miner, trip)) return;
        resumed = pauses;
        // Once on the long return, then again beyond the obsolete departure point.
        int south = p.getBlockZ() - departure.getZ();
        if (pauses >= 2 || south > (pauses == 0 ? distance - 32 : -16)) return;
        if (logs < 4 || pauses == 0 && south < 64 || pauses == 1 && south < -64)
            throw new AssertionError("Missed loaded checkpoint " + pauses + " at " + p.blockPosition() + " logs=" + logs);
        carried = logs;
        checkpoint = tasks.yieldForRetreat(miner, p);
        if (checkpoint == null || tasks.assigned(miner, trip)) throw new AssertionError("Scout did not yield");
        pauses++;
    }

    void verify(Tasks tasks, EntityPlayerMPFake p, Tasks.Completion end, MaterialTrip trip, int ticks) {
        tasks.claims().releaseYard(site);
        var feet = p.blockPosition();
        int logs = p.getInventory().countItem(Items.SPRUCE_LOG);
        int cut = p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG);
        int picked = p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG);
        if (end == null || !end.status().equals("succeeded") || !end.id().equals(checkpoint) || resumed != 2
                || logs < 4 || logs != carried || cut < logs || picked < logs
                || !p.onGround() || p.isInLiquid() || feet.getY() != floor.getY() || feet.distSqr(floor) > 36
                || !site.atSiteFloor(feet) || !p.level().getBlockState(feet.below()).is(Blocks.STONE_BRICKS))
            throw new AssertionError("Timber delivery " + end + " " + trip.detail() + " at=" + feet + " floor=" + floor
                    + " resumed=" + resumed + " logs=" + logs + " cut=" + cut + " picked=" + picked);
        Olympus.LOG.info("TIMBER_FLOOR ticks={} farthest={} resumed={} cut={} picked={} logs={} at={}",
                ticks, trip.farthest(), resumed, cut, picked, logs, feet);
    }
}
