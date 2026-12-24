package dev.olympus.server;

/**
 * How the ground lies under one section of a base, from the crew's own map. Up to three blocks of missing ground the builders
 * fill on their own. A deeper slope gets a terrace, and where even that is too deep the section cannot stand. Pure.
 */
final class SiteGrade {
    /** Missing ground that every building site fills without a plan for it. */
    static final int FOOTING = 3;
    /** The highest terrace a crew builds. */
    static final int DEEPEST = 12;
    /** A tuft of grass or a tree hides the ground of its column. The columns around tell its height. */
    static final int LOOK = 3;

    /**
     * @param drop   missing blocks below the lowest layer for each column of the section, X fastest. Zero where nothing is missing.
     * @param known  columns with a height, out of {@code all}
     * @param wet    columns with open water
     * @param deepest the largest drop
     */
    record Lie(int[] drop, int known, int wet, int all, int deepest) {
        /** The map has a hole here. Somebody has to go and look. */
        boolean blank() { return known + wet < all * 9 / 10; }
        /** Why nobody can build here, or null. */
        String trouble() {
            return wet * 2 > all ? "most of it would stand in open water" : deepest <= DEEPEST ? null
                    : "the ground falls away " + deepest + " blocks there, and " + DEEPEST + " is the most the crew fills";
        }
        boolean terrace() { return deepest > FOOTING; }
        int fill() { return terrace() ? java.util.Arrays.stream(drop).sum() : 0; }
    }

    private SiteGrade() {}

    /**
     * @param solid whether the section has a block in its lowest layer at this column
     * @param x     world position of its first column
     * @param y     world height of its lowest layer
     * @param reach how far to look around a column that nothing is known about, {@link #LOOK} or 0
     */
    static Lie read(DistrictLayout.Chart chart, boolean[] solid, int width, int depth, int x, int y, int z, int reach) {
        var reading = new Reading(solid, width, depth, x, y, z, reach);
        reading.go(chart, Integer.MAX_VALUE);
        return reading.lie();
    }

    /**
     * The same look at the ground in slices, for a wide section on the server thread. Every column of the map is asked for
     * once. What changes behind the reading shows the next time somebody reads.
     */
    static final class Reading {
        private static final int UNREAD = Integer.MIN_VALUE;
        private final boolean[] solid;
        private final int width, depth, x, y, z, reach;
        /** What the map said, with a rim for the columns next to the section. */
        private final int[] sheet, drop;
        private int next, known, wet, all, deepest, left;

        Reading(boolean[] solid, int width, int depth, int x, int y, int z, int reach) {
            this.solid = solid;
            this.width = width;
            this.depth = depth;
            this.x = x;
            this.y = y;
            this.z = z;
            this.reach = reach;
            sheet = new int[(width + 2 * reach) * (depth + 2 * reach)];
            java.util.Arrays.fill(sheet, UNREAD);
            drop = new int[width * depth];
        }

        boolean done() { return next == drop.length; }

        /**
         * @param chart the map as it is now, not one kept from an earlier slice
         * @param work  columns and looks at the map to spend. The last column may take 48 looks more.
         * @return what is left of it
         */
        int go(DistrictLayout.Chart chart, int work) {
            left = work;
            for (; next < drop.length && left > 0; next++) {
                left--;
                if (!solid[next]) continue;
                all++;
                int feet = feet(chart, next % width, next / width);
                if (feet == DistrictLayout.WATER) wet++;
                else if (feet > DistrictLayout.UNKNOWN) {
                    known++;
                    drop[next] = Math.max(0, y - feet);
                    deepest = Math.max(deepest, drop[next]);
                }
            }
            return Math.max(0, left);
        }

        Lie lie() {
            if (!done()) throw new IllegalStateException("The ground is not read yet");
            return new Lie(drop, known, wet, all, deepest);
        }

        /** The height of this column or the lowest one next to it. At most 48 looks. */
        private int feet(DistrictLayout.Chart chart, int dx, int dz) {
            int here = look(chart, dx, dz);
            for (int r = 1; r <= reach && here == DistrictLayout.UNKNOWN; r++) {
                int lowest = Integer.MAX_VALUE;
                for (int ax = -r; ax <= r; ax++) for (int az = -r; az <= r; az++) {
                    if (Math.max(Math.abs(ax), Math.abs(az)) != r) continue;
                    int near = look(chart, dx + ax, dz + az);
                    if (near > DistrictLayout.UNKNOWN) lowest = Math.min(lowest, near);
                }
                if (lowest != Integer.MAX_VALUE) here = lowest;
            }
            return here;
        }

        private int look(DistrictLayout.Chart chart, int dx, int dz) {
            int i = (dz + reach) * (width + 2 * reach) + dx + reach;
            if (sheet[i] == UNREAD) {
                left--;
                sheet[i] = chart.feet(x + dx, z + dz);
            }
            return sheet[i];
        }
    }
}
