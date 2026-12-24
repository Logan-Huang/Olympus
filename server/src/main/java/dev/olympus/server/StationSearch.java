package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The columns round a worker in which to look for a station's place, the nearest first. Pure. */
final class StationSearch {
    static final int REACH = 24;
    private static final int NEAR = 8;
    /** Every column nearby and every fourth one further off, about six hundred. */
    static final List<int[]> COLUMNS = columns();

    private StationSearch() {}

    private static List<int[]> columns() {
        var out = new ArrayList<int[]>();
        for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++) {
            int d = x * x + z * z;
            if (d == 0 || d > REACH * REACH || d > NEAR * NEAR && (x % 2 != 0 || z % 2 != 0)) continue;
            out.add(new int[]{x, z});
        }
        out.sort(Comparator.comparingInt(o -> o[0] * o[0] + o[1] * o[1]));
        return List.copyOf(out);
    }
}
