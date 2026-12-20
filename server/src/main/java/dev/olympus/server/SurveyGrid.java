package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** Coarse north-up context for a site vote. Only previously charted surface pixels
 * can appear here. No world handle, absolute coordinates or block names leave the chart. */
final class SurveyGrid {
    private static final int SIDE = 13;
    private static final int STRIDE = 2;
    private static final int RADIUS = SIDE / 2 * STRIDE;
    // MapColor IDs stored by the version 1 surface archive.
    private static final int WATER = 12, FIRE = 4;

    @FunctionalInterface
    interface Chart {
        String pixels(int chunkX, int chunkZ);
    }

    private SurveyGrid() {}

    /** At most nine tile lookups and 169 pixels. Missing tiles stay unknown. */
    static List<String> sample(int centerX, int centerZ, Chart chart) {
        int west = centerX - RADIUS, north = centerZ - RADIUS;
        char[] cells = new char[SIDE * SIDE];
        Arrays.fill(cells, '?');
        int[] heights = new int[cells.length];
        int lowest = Integer.MAX_VALUE;
        boolean seen = false;
        for (int cz = north >> 4; cz <= (centerZ + RADIUS) >> 4; cz++) {
            for (int cx = west >> 4; cx <= (centerX + RADIUS) >> 4; cx++) {
                String encoded = chart.pixels(cx, cz);
                if (encoded == null) continue;
                byte[] pixels = Base64.getDecoder().decode(encoded);
                int firstRow = Math.max(0, Math.ceilDiv(cz * 16 - north, STRIDE));
                int firstCol = Math.max(0, Math.ceilDiv(cx * 16 - west, STRIDE));
                for (int row = firstRow; row < SIDE && (north + row * STRIDE) >> 4 == cz; row++) {
                    for (int col = firstCol; col < SIDE && (west + col * STRIDE) >> 4 == cx; col++) {
                        int dx = (west + col * STRIDE) & 15, dz = (north + row * STRIDE) & 15;
                        int i = (dz * 16 + dx) * 2;
                        int pixel = (pixels[i] & 255) << 8 | (pixels[i + 1] & 255);
                        int color = pixel >> 9, height = pixel & 511;
                        if (height == 0) continue;
                        seen = true;
                        int index = row * SIDE + col;
                        if (color == WATER) cells[index] = 'W';
                        else if (color == FIRE) cells[index] = 'L';
                        else if (color == GroveChart.LEAVES || color == GroveChart.LOGS) cells[index] = 'T';
                        else {
                            heights[index] = height;
                            lowest = Math.min(lowest, height);
                        }
                    }
                }
            }
        }
        if (!seen) return null;
        for (int i = 0; i < heights.length; i++)
            if (heights[i] != 0) cells[i] = Character.forDigit(Math.min(35, heights[i] - lowest), 36);
        var rows = new ArrayList<String>(SIDE);
        for (int row = 0; row < SIDE; row++) rows.add(new String(cells, row * SIDE, SIDE));
        return List.copyOf(rows);
    }
}
