package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;

/** Footing relative to the mosaic. The last two steps are beside the pressure plate. */
record PyramidStair(int x, int y, int z) {
    static List<PyramidStair> route(int frontX, int frontZ) {
        var steps = new ArrayList<PyramidStair>();
        int[][] cells = {{0,3}, {1,3}, {1,2}, {2,2}, {2,1}, {2,0}, {2,-1}, {2,-2},
                {1,-2}, {0,-2}, {-1,-2}, {-2,-2}, {-2,-1}, {-1,-1}, {-1,0}};
        for (int i = 0; i < cells.length; i++) {
            int right = cells[i][0], forward = cells[i][1];
            steps.add(new PyramidStair(frontX * forward - frontZ * right,
                    1 - Math.min(i, 12), frontZ * forward + frontX * right));
        }
        return List.copyOf(steps);
    }
}
