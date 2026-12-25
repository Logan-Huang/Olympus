package dev.olympus.server;

import net.minecraft.core.BlockPos;

/**
 * The way round a building site. What lies behind it is not reached through a cut in the hill or through a half-built house:
 * whoever stands outside walks by way of its corners. Pure, unit tested.
 */
final class SiteRing {
    /** Blocks around the building that belong to the site, and from the building to the corners one walks by. */
    private static final int YARD = 4, CORNER = 8;

    private final int minX, minZ, maxX, maxZ;
    private final int[][] corners;

    SiteRing(BlockPos from, BlockPos to) {
        minX = Math.min(from.getX(), to.getX());
        minZ = Math.min(from.getZ(), to.getZ());
        maxX = Math.max(from.getX(), to.getX());
        maxZ = Math.max(from.getZ(), to.getZ());
        corners = new int[][]{{minX - CORNER, minZ - CORNER}, {maxX + CORNER, minZ - CORNER}, {maxX + CORNER, maxZ + CORNER}, {minX - CORNER, maxZ + CORNER}};
    }

    boolean holds(int x, int z) { return x >= minX - YARD && x <= maxX + YARD && z >= minZ - YARD && z <= maxZ + YARD; }

    /** Out of it even for somebody who stops two blocks short of this place. */
    boolean past(int x, int z) { return x < minX - YARD - 2 || x > maxX + YARD + 2 || z < minZ - YARD - 2 || z > maxZ + YARD + 2; }

    /** The corner to walk to first, or null when nothing is in between. One end inside the site has no way round. */
    BlockPos next(BlockPos feet, int x, int z) {
        int corner = first(feet.getX(), feet.getZ(), x, z);
        return corner < 0 ? null : new BlockPos(corners[corner][0], feet.getY(), corners[corner][1]);
    }

    /** Blocks to there, round the site where it is in between. */
    double way(int fromX, int fromZ, int x, int z) {
        int corner = first(fromX, fromZ, x, z);
        return corner < 0 ? Math.hypot(x - fromX, z - fromZ) : by(corner, fromX, fromZ, x, z);
    }

    private int first(int fromX, int fromZ, int x, int z) {
        if (holds(fromX, fromZ) || holds(x, z) || clear(fromX, fromZ, x, z)) return -1;
        int best = -1;
        for (int c = 0; c < 4; c++) if (by(c, fromX, fromZ, x, z) < (best < 0 ? Double.POSITIVE_INFINITY : by(best, fromX, fromZ, x, z))) best = c;
        return best;
    }

    /** The length of the way by this corner, and by one of its neighbours when that is needed. */
    private double by(int c, int fromX, int fromZ, int x, int z) {
        int cx = corners[c][0], cz = corners[c][1];
        if (!clear(fromX, fromZ, cx, cz)) return Double.POSITIVE_INFINITY;
        double there = Math.hypot(cx - fromX, cz - fromZ);
        if (clear(cx, cz, x, z)) return there + Math.hypot(x - cx, z - cz);
        double rest = Double.POSITIVE_INFINITY;
        for (int side = 1; side <= 3; side += 2) {
            var next = corners[(c + side) % 4];
            if (clear(next[0], next[1], x, z)) rest = Math.min(rest, Math.hypot(next[0] - cx, next[1] - cz) + Math.hypot(x - next[0], z - next[1]));
        }
        return there + rest;
    }

    /** The straight line keeps out of the site. */
    private boolean clear(double fromX, double fromZ, double x, double z) {
        double in = 0, out = 1;
        double[][] axes = {{fromX, x - fromX, minX - YARD, maxX + YARD}, {fromZ, z - fromZ, minZ - YARD, maxZ + YARD}};
        for (var a : axes) {
            if (a[1] == 0) {
                if (a[0] < a[2] || a[0] > a[3]) return true;
                continue;
            }
            double one = (a[2] - a[0]) / a[1], other = (a[3] - a[0]) / a[1];
            in = Math.max(in, Math.min(one, other));
            out = Math.min(out, Math.max(one, other));
        }
        return in > out;
    }
}
