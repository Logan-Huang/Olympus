package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import java.util.Map;

/** Compare walk destinations from the failed survey's own observations. No world reads. */
final class Clearing {
    private Clearing() {}

    /** Prefer a contiguous level opening over a narrow bank, a roof of leaves or a staircase. */
    static double score(Cell center, Surface height, Map<Cell, Surface> observed) {
        double open = 0;
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            var ground = observed.get(new Cell(center.x() + dx, center.z() + dz));
            if (ground == null) continue;
            double difference = Math.abs(ground.y() - height.y());
            if (!ground.usable() || !ground.jumpClear() || difference > 1) open -= 0.5;
            else if (difference < 0.001) open += 1;
            else if (difference == 1) open += 0.15;
        }
        return open * 0.35;
    }

    /** Each gallery column uses the two inner work lanes. Only the station strip needs the third row. */
    static int slot(int index, int width, int inset) {
        return index + (index < width - 2 * inset ? inset : 2 * inset);
    }
}
