package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;

import java.util.LinkedHashMap;

/** A single house survey's shared measurements. Only an occluded column can reuse a sighting.
 * Navigation, excavation and placement always check the live view again. */
final class SiteNotes {
    static final int LIFETIME = 600;
    private static final int CAPACITY = 4096;
    private final LinkedHashMap<Cell, Observation> reports = new LinkedHashMap<>();
    record Observation(Surface floor, boolean soil, int clearance, int tick) {}
    private int borrowed;

    Observation read(Cell cell, int y, int tick) {
        var report = reports.get(cell);
        if (report == null || tick - report.tick() > LIFETIME || tick < report.tick()
                || Math.abs(y - report.floor().y()) > GroundPlan.MAX_RISE) return null;
        return report;
    }

    void record(Cell cell, Observation observation) {
        reports.remove(cell);
        if (!observation.floor().usable() || !observation.floor().jumpClear()) return;
        reports.put(cell, observation);
        if (reports.size() > CAPACITY) reports.pollFirstEntry();
    }

    int borrowed() { return borrowed; }

    Observation measure(EntityPlayerMPFake p, NavigationTerrain terrain, Cell cell, int surveyTop) {
        int tick = p.level().getServer().getTickCount();
        var floor = terrain.at(cell);
        if (floor == Surface.UNKNOWN) {
            var earlier = read(cell, p.getBlockY(), tick);
            // A mob, a changed floor, an unloaded chunk or a failed headroom check
            // at the same column never qualifies as a report from behind a rise.
            if (earlier != null && terrain.hiddenBehindBank(cell, earlier.floor().y())) {
                borrowed++;
                return earlier;
            }
        }
        boolean soil = false;
        int clearance = 0;
        if (floor.usable()) {
            var top = BlockPos.containing(cell.x(), floor.y() - 0.01, cell.z());
            var block = p.level().getBlockState(top);
            if (block.is(BlockTags.LEAVES) || !Protection.permits(p, top)) floor = Surface.UNKNOWN;
            // A standing torch is walkable, but would block a wall or footing. Keep the approach
            // walkable and replace any old clearance report with zero on a fresh sighting.
            else if (floor.jumpClear() && !visibleTorch(p, top.above())) {
                soil = Excavate.soil(block);
                clearance = 3;
                int limit = surveyTop > 5 ? Math.min(Blueprint.MAX_ESTATE_TOP + 3, Math.max(10, surveyTop + 3)) : 7;
                for (int h = 4; h <= limit; h++) {
                    if (!terrain.clear(cell.x() + 0.5, floor.y() + h + 0.1, cell.z() + 0.5)) break;
                    clearance = h;
                }
            }
        }
        var sample = new Observation(floor, soil, clearance, tick);
        record(cell, sample);
        return sample;
    }

    private static boolean visibleTorch(EntityPlayerMPFake player, BlockPos feet) {
        return Sight.sees(player, feet) && player.level().getBlockState(feet).is(Blocks.TORCH);
    }
}
