package dev.olympus.server;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;

/**
 * What the walks over one site are for and what comes of them. Counters for the log, nothing here decides anything.
 * A way is all walking of one builder without a break, whatever number of routes it takes. A job is one block to lay or one
 * cell to clear, with all the walking and climbing for it.
 */
final class SiteWalks {
    enum End { LAID, OTHERS, PUT_OFF, LEFT }

    /** Purposes and reasons told apart at most. */
    private static final int KINDS = 48;
    /** Longer than the straight line by this, and it is a way round something. */
    private static final double ROUND = 1.5;
    /** Blocks in a tick that are no step. */
    private static final double STILL = 0.03;
    private static final int NORTH = 1, EAST = 2, SOUTH = 4, WEST = 8;
    private static final Pattern NUMBERS = Pattern.compile("-?\\d+(, -?\\d+)*");

    /** A way round something that takes so many ticks is told one by one, as many as this for a site. */
    private static final int LONG = 100, TOLD = 400;

    /** A long way round. */
    record Round(String aim, int fromX, int fromY, int fromZ, int ticks, double blocks, double straight) {}

    private static final class Ways {
        int count, ticks, stood, round, roundTicks, corner, cornerTicks, across, acrossTicks, inOut, inOutTicks;
        double blocks, straight;
    }

    private final int minX, minZ, width, length;
    private int told;
    private final BiPredicate<String, BlockPos> done;
    private final Map<String, Ways> ways = new TreeMap<>();
    private final Map<String, EnumMap<End, int[]>> jobs = new TreeMap<>();
    /** Times and ticks by what kept the builder from the block at the end of the way. */
    private final Map<String, int[]> putOff = new TreeMap<>(), left = new TreeMap<>();

    /** @param done whether the job of this kind at this cell needs nothing more, whoever did it */
    SiteWalks(BlockPos corner, int width, int length, BiPredicate<String, BlockPos> done) {
        minX = corner.getX();
        minZ = corner.getZ();
        this.width = width;
        this.length = length;
        this.done = done;
    }

    /** One builder. */
    final class Walker {
        private Object walk;
        private String aim, kind;
        private BlockPos cell;
        private int last = Integer.MIN_VALUE, ticks, stood, walked, climbed;
        /** Whether the block for the job was in the pack when it began, and whether it was gone when a later way began. */
        private boolean had, lost;
        private double fromX, fromY, fromZ, x, z, blocks;
        private Round round;
        private End end;
        private String why;

        /**
         * Once a tick, after its turn.
         *
         * @param walk the walk it is on, or null
         * @param kind what it has to do, or null, and at which cell
         * @param has whether its pack holds the block for that, asked when a job and when a way begins, or null when it needs none
         * @param reason what it says that it does
         * @return the way that has just come to its end when it was a long one, or null
         */
        Round tick(int now, Object walk, boolean climbs, String kind, BlockPos cell, BooleanSupplier has, String reason, double x, double y, double z) {
            round = null;
            boolean other = !is(kind, cell), on = this.walk != null, follows = now == last + 1;
            if (on && follows) step(x, z);
            if (on && (!follows || walk == null || other && walk != this.walk)) arrive();
            if (other) {
                if (this.kind != null) over(reason);
                this.kind = kind;
                this.cell = cell;
                had = has == null || has.getAsBoolean();
                lost = false;
            }
            if (walk != null && aim == null) {
                if (had && !lost && !other && has != null) lost = !has.getAsBoolean();
                aim = kind == null ? "free " + plain(reason) : kind.toLowerCase(Locale.ROOT) + (has == null || has.getAsBoolean() ? "" : " going for the block");
                fromX = x;
                fromY = y;
                fromZ = z;
            }
            this.walk = walk;
            this.x = x;
            this.z = z;
            last = now;
            if (walk != null) walked++;
            if (climbs) climbed++;
            return round;
        }

        /** Its own hand has laid this block or cleared this cell. */
        void did(String kind, BlockPos cell) { if (is(kind, cell)) end = End.LAID; }

        void putOff(String kind, BlockPos cell, String why) {
            if (!is(kind, cell)) return;
            end = End.PUT_OFF;
            this.why = why;
        }

        private boolean is(String kind, BlockPos cell) { return kind == null ? this.kind == null : kind.equals(this.kind) && cell.equals(this.cell); }

        private void step(double x, double z) {
            double step = Math.hypot(x - this.x, z - this.z);
            blocks += step;
            ticks++;
            if (step < STILL) stood++;
            this.x = x;
            this.z = z;
        }

        private void arrive() {
            var sum = ways.computeIfAbsent(room(ways, aim), key -> new Ways());
            double straight = Math.hypot(x - fromX, z - fromZ);
            sum.count++;
            sum.ticks += ticks;
            sum.stood += stood;
            sum.blocks += blocks;
            sum.straight += straight;
            if (blocks > ROUND * Math.max(1, straight)) {
                sum.round++;
                sum.roundTicks += ticks;
                if (ticks >= LONG && told < TOLD) {
                    told++;
                    round = new Round(aim, (int) Math.floor(fromX), (int) Math.round(fromY), (int) Math.floor(fromZ), ticks, blocks, straight);
                }
            }
            int from = side(fromX, fromZ), to = side(x, z), both = from | to;
            if (from == 0 != (to == 0)) {
                sum.inOut++;
                sum.inOutTicks += ticks;
            } else if ((from & to) == 0 && from != 0) {
                boolean across = (both & (NORTH | SOUTH)) == (NORTH | SOUTH) || (both & (EAST | WEST)) == (EAST | WEST);
                if (across) sum.across++; else sum.corner++;
                if (across) sum.acrossTicks += ticks; else sum.cornerTicks += ticks;
            }
            aim = null;
            ticks = stood = 0;
            blocks = 0;
        }

        private void over(String reason) {
            if (walked + climbed > 0) {
                String kind = this.kind + (!had ? " lacking the block" : lost ? " losing the block" : "");
                var how = end != null ? end : done.test(this.kind, cell) ? End.OTHERS : End.LEFT;
                add(jobs.computeIfAbsent(kind, key -> new EnumMap<>(End.class)).computeIfAbsent(how, key -> new int[3]));
                if (how == End.PUT_OFF) add(putOff.computeIfAbsent(room(putOff, kind.toLowerCase(Locale.ROOT) + " " + plain(why)), key -> new int[3]));
                if (how == End.LEFT) add(left.computeIfAbsent(room(left, kind.toLowerCase(Locale.ROOT) + " " + plain(reason)), key -> new int[3]));
            }
            walked = climbed = 0;
            end = null;
            why = null;
        }

        private void add(int[] sum) {
            sum[0]++;
            sum[1] += walked;
            sum[2] += climbed;
        }
    }

    /** The sides of the plot that this place lies on: two at a corner, none within the plot. */
    private int side(double x, double z) {
        return (x < minX ? WEST : x >= minX + width ? EAST : 0) | (z < minZ ? NORTH : z >= minZ + length ? SOUTH : 0);
    }

    /**
     * For each purpose the ways, their ticks, those standing, the blocks walked and straight. Then as ways/ticks: half as long again as straight,
     * round one corner of the plot, to the opposite side, into the plot or out of it. For each kind of job how it ended, as jobs/ticks walked/ticks climbed,
     * those apart that began without the block in the pack, and those that lost it before one of their ways began.
     */
    String line() {
        return "ways=\"" + ways.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, Ways> e) -> -e.getValue().ticks)).limit(12).map(e -> {
            var w = e.getValue();
            return String.format(Locale.ROOT, "%s: %d/%d stood=%d blocks=%.0f/%.0f round=%d/%d corner=%d/%d across=%d/%d inout=%d/%d", e.getKey(), w.count, w.ticks,
                    w.stood, w.blocks, w.straight, w.round, w.roundTicks, w.corner, w.cornerTicks, w.across, w.acrossTicks, w.inOut, w.inOutTicks);
        }).collect(Collectors.joining("; ")) + "\" jobs=\"" + jobs.entrySet().stream().map(e -> e.getKey().toLowerCase(Locale.ROOT) + ": " + e.getValue().entrySet().stream()
                .map(end -> end.getKey().name().toLowerCase(Locale.ROOT) + "=" + shown(end.getValue())).collect(Collectors.joining(" "))).collect(Collectors.joining("; "))
                + "\" putOff=\"" + top(putOff) + "\" left=\"" + top(left) + "\"";
    }

    private static String top(Map<String, int[]> sums) {
        return sums.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> -e.getValue()[1] - e.getValue()[2])).limit(8)
                .map(e -> e.getKey() + "=" + shown(e.getValue())).collect(Collectors.joining("; "));
    }

    private static String shown(int[] sum) { return sum[0] + "/" + sum[1] + "/" + sum[2]; }
    private static String plain(String why) { return why == null || why.isEmpty() ? "-" : NUMBERS.matcher(why).replaceAll("*"); }
    private static String room(Map<String, ?> sums, String key) { return sums.size() < KINDS || sums.containsKey(key) ? key : "other"; }
}
