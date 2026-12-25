package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * The step up to a small tree whose crown begins one block above the ground. Nobody can stand there before a leaf is cut. At the
 * lodge of the 25th sixteen residents stood two blocks from the same trunk, with the log in plain view, and went home without it.
 * Pure, unit tested.
 */
final class CrownStep {
    private CrownStep() {}

    /** No tree is approached from farther away than this many quarter blocks. */
    private static final int FAR = 16;

    /**
     * Cells that have to be open for one step up towards a trunk, in the order in which they are needed: the room for the jump,
     * then head and feet on the way, up to beside the trunk. Ten at most.
     * @param root the lowest log of the trunk
     */
    static List<BlockPos> over(double x, double y, double z, BlockPos root) {
        int feet = (int) Math.floor(y + 1.0e-4), up = feet + 1;
        if (root.getY() < up) return List.of();
        var here = BlockPos.containing(x, feet, z);
        var cells = new LinkedHashSet<BlockPos>();
        cells.add(here.atY(feet + 2));
        double dx = root.getX() + 0.5 - x, dz = root.getZ() + 0.5 - z, away = Math.hypot(dx, dz);
        for (int i = 1; i <= FAR && cells.size() < 9 && away - i * 0.25 > 0; i++) {
            var at = BlockPos.containing(x + dx * i * 0.25 / away, up, z + dz * i * 0.25 / away);
            if (at.getX() == root.getX() && at.getZ() == root.getZ()) break;
            if (at.getX() == here.getX() && at.getZ() == here.getZ()) continue;
            cells.add(at.above());
            cells.add(at);
        }
        return new ArrayList<>(cells);
    }
}
