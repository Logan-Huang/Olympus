package dev.olympus.server;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SiteGradeTest {
    /** The reading as it was before it came in slices: every column with all its neighbours, in one go. */
    private static SiteGrade.Lie whole(DistrictLayout.Chart chart, boolean[] solid, int width, int depth, int x, int y, int z, int reach) {
        var drop = new int[width * depth];
        int known = 0, wet = 0, all = 0, deepest = 0;
        for (int dz = 0; dz < depth; dz++) for (int dx = 0; dx < width; dx++) {
            int i = dz * width + dx;
            if (!solid[i]) continue;
            all++;
            int here = chart.feet(x + dx, z + dz);
            for (int r = 1; r <= reach && here == DistrictLayout.UNKNOWN; r++) {
                int lowest = Integer.MAX_VALUE;
                for (int ax = -r; ax <= r; ax++) for (int az = -r; az <= r; az++) {
                    if (Math.max(Math.abs(ax), Math.abs(az)) != r) continue;
                    int near = chart.feet(x + dx + ax, z + dz + az);
                    if (near > DistrictLayout.UNKNOWN) lowest = Math.min(lowest, near);
                }
                if (lowest != Integer.MAX_VALUE) here = lowest;
            }
            if (here == DistrictLayout.WATER) wet++;
            else if (here > DistrictLayout.UNKNOWN) {
                known++;
                drop[i] = Math.max(0, y - here);
                deepest = Math.max(deepest, drop[i]);
            }
        }
        return new SiteGrade.Lie(drop, known, wet, all, deepest);
    }

    private static void same(SiteGrade.Lie wanted, SiteGrade.Lie read, String where) {
        assertArrayEquals(wanted.drop(), read.drop(), where);
        assertEquals(wanted.known(), read.known(), where);
        assertEquals(wanted.wet(), read.wet(), where);
        assertEquals(wanted.all(), read.all(), where);
        assertEquals(wanted.deepest(), read.deepest(), where);
        assertEquals(wanted.trouble(), read.trouble(), where);
        assertEquals(wanted.blank(), read.blank(), where);
    }

    private static int[] ground(Random random, int size, int blank) {
        var out = new int[size];
        for (int i = 0; i < size; i++) out[i] = random.nextInt(100) < blank ? DistrictLayout.UNKNOWN : switch (random.nextInt(12)) {
            case 0 -> DistrictLayout.WATER;
            case 1 -> DistrictLayout.HAZARD;
            default -> 50 + random.nextInt(20);
        };
        return out;
    }

    @Test void slicesGiveTheSameAnswerAsOneLook() {
        var random = new Random(9);
        for (int round = 0; round < 200; round++) {
            int width = 1 + random.nextInt(24), depth = 1 + random.nextInt(24), reach = round % 4 == 0 ? 0 : SiteGrade.LOOK;
            int w = width + 6, x = random.nextInt(400) - 200, z = random.nextInt(400) - 200;
            var map = ground(random, w * (depth + 6), new int[]{0, 40, 95, 100}[round / 4 % 4]);
            var solid = new boolean[width * depth];
            for (int i = 0; i < solid.length; i++) solid[i] = random.nextInt(5) > 0;
            var looks = new int[1];
            DistrictLayout.Chart chart = (cx, cz) -> {
                looks[0]++;
                return map[(cz - z + 3) * w + cx - x + 3];
            };
            var wanted = whole(chart, solid, width, depth, x, 64, z, reach);
            same(wanted, SiteGrade.read(chart, solid, width, depth, x, 64, z, reach), "round " + round);
            for (int work : new int[]{1, 7, 100}) {
                var reading = new SiteGrade.Reading(solid, width, depth, x, 64, z, reach);
                int slices = 0, total = 0;
                while (!reading.done()) {
                    assertThrows(IllegalStateException.class, reading::lie);
                    looks[0] = 0;
                    reading.go(chart, work);
                    assertTrue(looks[0] <= work + 48, looks[0] + " looks in a slice of " + work);
                    total += looks[0];
                    assertTrue(++slices <= solid.length, "every slice gets on");
                }
                assertTrue(total <= w * (depth + 6), "every column of the map once, not " + total);
                same(wanted, reading.lie(), "round " + round + " in slices of " + work);
            }
        }
    }

    @Test void groundThatChangesShowsInTheRestAndInTheNextReading() {
        var solid = new boolean[40 * 40];
        java.util.Arrays.fill(solid, true);
        var reading = new SiteGrade.Reading(solid, 40, 40, 0, 64, 0, SiteGrade.LOOK);
        // One unit for the column and one for the look at it.
        assertEquals(0, reading.go((x, z) -> 60, 1600));
        assertFalse(reading.done());
        DistrictLayout.Chart later = (x, z) -> 58;
        assertEquals(400, reading.go(later, 2000));
        var lie = reading.lie();
        assertEquals(4, lie.drop()[799]);
        assertEquals(6, lie.drop()[800]);
        assertEquals(6, lie.deepest());
        same(whole(later, solid, 40, 40, 0, 64, 0, SiteGrade.LOOK), SiteGrade.read(later, solid, 40, 40, 0, 64, 0, SiteGrade.LOOK), "the next one");
    }
}
