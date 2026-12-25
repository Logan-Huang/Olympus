package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;

import java.util.Arrays;

/**
 * For the log of a test only: what the plots near an order really look like, beside what the crew has seen of them. Reads
 * the height map, which nothing in the shipped code does. The earth of a plot is what lies above and below its middle height.
 */
final class PlotMap {
    private final int[] real, seen;
    private final int x0, z0, size;

    private PlotMap(int x0, int z0, int size) {
        this.x0 = x0;
        this.z0 = z0;
        this.size = size;
        real = new int[size * size];
        seen = new int[size * size];
    }

    private record Plot(int x, int z, int relief, int earth, int known, boolean wet) {}

    static void log(Logger log, int tick, ServerLevel world, DistrictLayout.Chart chart, BlockPos ahead, int w, int l) {
        int far = 24, size = 2 * far + Math.max(w, l) + 2;
        var map = new PlotMap(ahead.getX() - size / 2, ahead.getZ() - size / 2, size);
        for (int i = 0; i < size * size; i++) {
            int x = map.x0 + i % size, z = map.z0 + i / size;
            world.getChunk(x >> 4, z >> 4);
            int feet = world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            map.real[i] = world.getFluidState(new BlockPos(x, feet - 1, z)).isEmpty() ? feet : DistrictLayout.WATER;
            map.seen[i] = chart.feet(x, z);
        }
        for (int reach : new int[]{StudioSite.REACH, far}) {
            int unknown = 0, steep = 0, wet = 0, good = 0;
            Plot best = null;
            for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz > reach * reach) continue;
                var plot = map.plot(ahead.getX() + dx - (w - 1) / 2, ahead.getZ() + dz - (l - 1) / 2, w, l);
                if (plot.wet()) wet++;
                else if (plot.known() * 10 < w * l * 7) unknown++;
                else if (plot.relief() > StudioSite.MAX_RELIEF) steep++;
                else good++;
                if (!plot.wet() && (best == null || plot.earth() < best.earth())) best = plot;
            }
            log.info("ORDINARY plots tick={} reach={} unknown={} steep={} wet={} good={} best={}", tick, reach, unknown, steep, wet, good, best);
        }
        log.info("ORDINARY plots tick={} asked={}", tick, map.plot(ahead.getX() - (w - 1) / 2, ahead.getZ() - (l - 1) / 2, w, l));
    }

    private Plot plot(int x, int z, int w, int l) {
        var heights = new int[w * l];
        int known = 0;
        for (int i = 0; i < w * l; i++) {
            int at = x - x0 + i % w + (z - z0 + i / w) * size;
            heights[i] = real[at];
            if (heights[i] == DistrictLayout.WATER) return new Plot(x, z, 0, 0, 0, true);
            if (seen[at] != DistrictLayout.UNKNOWN) known++;
        }
        Arrays.sort(heights);
        int middle = heights[heights.length / 2];
        return new Plot(x, z, heights[heights.length - 1] - heights[0], Arrays.stream(heights).map(h -> Math.abs(h - middle)).sum(), known, false);
    }
}
