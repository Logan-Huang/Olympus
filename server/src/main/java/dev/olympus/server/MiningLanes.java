package dev.olympus.server;

import java.util.LinkedHashSet;

/** Crewmates report only treads they actually stood on. No terrain or ore lookup. */
final class MiningLanes {
    private record Tread(int x, int y, int z) {}
    private final LinkedHashSet<Tread> surveyed = new LinkedHashSet<>();

    void report(int x, int y, int z) {
        if (y > -46) return;
        surveyed.addLast(new Tread(x, y, z));
        if (surveyed.size() > 16384) surveyed.removeFirst();
    }

    // When the branch gets far from the bottom landing, open a crosscut
    // and aim the next parallel branch back towards the same staircase.
    // The extra cost is always smaller than reusing a surveyed lane.
    static int distanceCost(int x, int z, int dx, int dz) {
        int along = x*dx + z*dz;
        if (along < 0 || Math.max(Math.abs(x),Math.abs(z)) <= 112) return 0;
        return along <= 16 ? 1 : 2;
    }

    // Rank an eight-step survey. Prefer fresh walls to crossing a used branch,
    // and a crossing to walking the same branch or sampling the same walls.
    int overlap(int x, int y, int z, int dx, int dz) {
        int score = 0;
        for (int i = 2; i <= 8; i += 2) {
            int atX = x + dx * i, atZ = z + dz * i;
            if (surveyed.contains(new Tread(atX, y, atZ))) {
                score += 12;
                continue;
            }
            for (int n = 1; n <= 4; n++) {
                if (surveyed.contains(new Tread(atX + dz*n, y, atZ - dx*n))
                        || surveyed.contains(new Tread(atX - dz*n, y, atZ + dx*n))) {
                    score += 5 - n;
                    break;
                }
            }
        }
        return score;
    }
}
