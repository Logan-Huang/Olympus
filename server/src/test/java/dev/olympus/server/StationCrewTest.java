package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A whole house laid on paper: every builder takes the best place that is left, walks, climbs and lays at a player's pace.
 * Nobody can get anywhere but on foot over what stands, or over a pillar of its own.
 */
class StationCrewTest {
    private static final java.lang.management.ThreadMXBean CLOCK = java.lang.management.ManagementFactory.getThreadMXBean();
    private static final int YARD = 6;

    static class House implements StationPlan.Site, SchematicRoute.Ground, SiteWays.House {
        final int width, length, height;
        final int[] owner;
        /** 0 nothing planned, 1 open, 2 laid. */
        final byte[] cells;
        /** Sides of a neighbor that give the right state, and where to look for it. */
        final byte[] sides, look;
        final Set<Long> taken = new HashSet<>();
        SiteWays ways;
        int left, who, low;

        House(int width, int length, int height) {
            this.width = width;
            this.length = length;
            this.height = height;
            cells = new byte[width * length * height];
            owner = new int[cells.length];
            sides = new byte[cells.length];
            look = new byte[cells.length];
            Arrays.fill(sides, (byte) StationPlan.ALL);
            Arrays.fill(look, (byte) -1);
            Arrays.fill(owner, -1);
        }

        void plan(int x, int y, int z) {
            if (cells[index(x, y, z)] == 0) left++;
            cells[index(x, y, z)] = 1;
        }

        int index(int x, int y, int z) { return (y * length + z) * width + x; }
        byte cell(int x, int y, int z) { return x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length ? 0 : cells[index(x, y, z)]; }

        @Override public int open(int x, int y, int z) {
            if (cell(x, y, z) != 1) return -1;
            int i = index(x, y, z);
            return owner[i] >= 0 && owner[i] != who || y > low + 11 ? -1 : i;
        }
        int lowest() {
            for (int i = 0; i < cells.length; i++) if (cells[i] == 1) return i / width / length / 4 * 4;
            return height;
        }
        @Override public boolean waits(int t) { return t >= width * length && cells[t - width * length] == 1; }
        @Override public int sides(int t) { return sides[t]; }
        @Override public int look(int t) { return look[t]; }
        @Override public int item(int t) { return 0; }
        @Override public int stock(int item) { return 999; }
        @Override public boolean solid(int x, int y, int z) { return y < 0 || cell(x, y, z) == 2; }
        @Override public double way(int x, int y, int z) {
            var way = ways.to(x, y, z);
            return way == null || cell(x, y + 1, z) == 1 ? -1 : way.ticks();
        }
        @Override public int climb(int x, int y, int z) { return ways.to(x, y, z).climb(); }
        @Override public boolean room(int x, int y, int z) { return y >= 0 && cell(x, y, z) == 0; }
        @Override public boolean taken(int x, int z) { return taken.contains((long) x << 32 | z & 0xffffffffL); }

        @Override public double stand(Cell feet) {
            return solid(feet.x(), feet.y() - 1, feet.z()) && clear(feet) && clear(feet.offset(0, 1, 0)) ? feet.y() : Double.NaN;
        }
        @Override public boolean clear(Cell cell) { return !solid(cell.x(), cell.y(), cell.z()); }
        @Override public int top(int x, int z) {
            for (int y = height - 1; y >= 0; y--) if (cell(x, y, z) == 2) return y + 1;
            return Integer.MIN_VALUE;
        }
    }

    /** Floors at every fifth course and walls round the outside with a door. */
    private static House box(int width, int length, int storeys) {
        var house = new House(width, length, 5 * storeys + 1);
        for (int y = 0; y < house.height; y++) for (int z = 0; z < length; z++) for (int x = 0; x < width; x++) {
            boolean wall = x == 0 || z == 0 || x == width - 1 || z == length - 1;
            boolean door = z == 0 && x == width / 2 && (y == 1 || y == 2);
            if ((y % 5 == 0 || wall) && !door) house.plan(x, y, z);
        }
        return house;
    }

    /** Four walls under a steep roof whose middle is out of reach from any pillar beside it. */
    private static House gabled(int width, int length) {
        int eaves = 6;
        var house = new House(width, length, eaves + (length + 1) / 2);
        for (int z = 0; z < length; z++) for (int x = 0; x < width; x++) {
            int roof = eaves + Math.min(z, length - 1 - z);
            house.plan(x, 0, z);
            house.plan(x, roof, z);
            boolean gable = x == 1 || x == width - 2;
            if (z == 0 || z == length - 1 || x == 0 || x == width - 1 || !gable && z != 1 && z != length - 2) continue;
            for (int y = 1; y < roof; y++) if (z != 1 || x != width / 2 || y > 2) house.plan(x, y, z);
        }
        return house;
    }

    private static final class Builder {
        Cell at, foot, top;
        int[] section = {};
        double free;
    }

    record Pace(double ticks, int stations, int pillars, int left, double each) {}

    static Pace build(House house, int crew) {
        int all = house.left, stations = 0, pillars = 0;
        var min = new Cell(-YARD, -1, -YARD);
        var max = new Cell(house.width + YARD - 1, house.height + 2, house.length + YARD - 1);
        var builders = new ArrayList<Builder>();
        for (int i = 0; i < crew; i++) {
            var b = new Builder();
            b.at = new Cell(-3, 0, i % house.length);
            builders.add(b);
        }
        double now = 0, work = 0;
        long cpu = 0, worst = 0;
        int waits = 0, searches = 0;
        while (house.left > 0 && waits < 40 * crew) {
            var b = builders.stream().min(Comparator.comparingDouble(o -> o.free)).orElseThrow();
            now = b.free;
            for (int t : b.section) if (house.cells[t] == 1) { house.cells[t] = 2; house.left--; }
            b.section = new int[0];
            house.who = builders.indexOf(b);
            house.low = house.lowest();
            house.taken.clear();
            for (var o : builders) if (o != b) {
                house.taken.add((long) o.at.x() << 32 | o.at.z() & 0xffffffffL);
                if (o.top != null) house.taken.add((long) o.top.x() << 32 | o.top.z() & 0xffffffffL);
            }
            long began = CLOCK.getCurrentThreadCpuTime();
            house.ways = b.foot == null ? SiteWays.walking(house, house, b.at, b.at.y(), 12, min, max)
                    : SiteWays.perched(house, b.at, b.at.y(), b.foot, b.top, 12, min, max);
            StationPlan.Station best = null;
            for (var middle : new Cell[]{b.at, nearest(house, b.at)}) {
                if (middle == null || best != null) continue;
                int[] lo = {Math.max(0, middle.x() - 9), 0, Math.max(0, middle.z() - 9)};
                int[] hi = {Math.min(house.width - 1, middle.x() + 9), house.height - 1, Math.min(house.length - 1, middle.z() + 9)};
                if (lo[0] > hi[0] || lo[2] > hi[2]) continue;
                List<StationPlan.Station> found = StationPlan.find(house, new StationPlan.Body(b.at.x(), b.at.y(), b.at.z(), true), lo, hi, 1);
                if (!found.isEmpty()) best = found.getFirst();
            }
            long spent = CLOCK.getCurrentThreadCpuTime() - began;
            cpu += spent;
            worst = Math.max(worst, spent);
            searches++;
            var way = best == null ? null : house.ways.to(best.x(), best.base(), best.z());
            if (b.foot != null && (best == null || way.down())) {
                double down = StationPlan.WALK * (Math.abs(b.at.x() - b.top.x()) + Math.abs(b.at.z() - b.top.z())) + StationPlan.DOWN * (b.top.y() - b.foot.y());
                b.at = b.foot;
                b.foot = b.top = null;
                b.free = now + down;
                work += down;
                continue;
            }
            if (best == null) {
                b.free = now + 20;
                waits++;
                // Left on a ledge by its own work. The crew has a way down for that, here it only takes its time.
                if (b.at.y() > 2) {
                    b.at = new Cell(-3, 0, b.at.z());
                    b.free += 200;
                }
                continue;
            }
            waits = 0;
            stations++;
            var feet = new Cell(best.x(), best.y(), best.z());
            boolean stays = b.at.x() == best.x() && b.at.z() == best.z() && b.at.y() == best.base();
            double ticks = (stays ? 0 : way.ticks() + StationPlan.SETTLE) + StationPlan.UP * best.height() + StationPlan.PLACE * best.cells().length;
            if (way.board() != null) {
                b.foot = way.board()[0];
                b.top = way.board()[1];
                int height = b.top.y() - b.foot.y();
                pillars += height;
                ticks += StationPlan.UP * height;
            } else if (best.height() > 0) {
                if (b.foot == null) b.foot = new Cell(best.x(), best.base(), best.z());
                b.top = feet;
                pillars += best.height();
            }
            b.section = best.cells();
            for (int t : b.section) house.owner[t] = house.who;
            work += ticks;
            b.free = now + ticks;
            b.at = feet;
        }
        for (int i = 0, shown = 0; i < house.cells.length && shown < 6; i++) if (house.cells[i] == 1) {
            shown++;
            System.out.println("PAPER left " + i % house.width + "," + i / house.width / house.length + "," + i / house.width % house.length + " body " + builders.getFirst().at);
        }
        double end = builders.stream().mapToDouble(o -> o.free).max().orElse(now);
        System.out.printf("PAPER %dx%dx%d crew=%d blocks=%d left=%d ticks=%.0f per1000=%.0f each=%.0f stations=%d perStation=%.1f pillars=%d busy=%.0f%% search=%.2fms worst=%.2fms%n",
                house.width, house.length, house.height, crew, all, house.left, end, 1000 * all / end, 1000 * all / end / crew, stations, (double) all / stations, pillars, 100 * work / end / crew, cpu / 1e6 / searches, worst / 1e6);
        return new Pace(end, stations, pillars, house.left, all / end / crew);
    }

    private static Cell nearest(House house, Cell at) {
        Cell best = null;
        int score = Integer.MAX_VALUE;
        for (int i = 0; i < house.cells.length; i++) {
            int x = i % house.width, z = i / house.width % house.length, y = i / house.width / house.length;
            if (house.open(x, y, z) < 0 || house.waits(i)) continue;
            int s = Math.abs(x - at.x()) + Math.abs(z - at.z()) + Math.abs(y - at.y());
            if (s < score) { score = s; best = new Cell(x, y, z); }
        }
        return best;
    }

    @Test void aHouseIsLaidFromFewPlacesWithFewPillars() {
        var one = build(box(26, 13, 1), 1);
        assertEquals(0, one.left);
        assertTrue(one.pillars < 200, "pillars " + one.pillars);
    }

    @Test void aRoofIsLaidFromOnTopOfIt() {
        var one = build(gabled(26, 14), 1);
        assertEquals(0, one.left);
        assertTrue(one.pillars < 200, "pillars " + one.pillars);
        assertEquals(0, build(gabled(26, 14), 8).left);
    }

    @Test void moreBuildersShareTheHouse() {
        var one = build(box(36, 24, 2), 1);
        assertEquals(0, one.left);
        for (int crew : new int[]{4, 8, 16}) {
            var many = build(box(36, 24, 2), crew);
            assertEquals(0, many.left);
            assertTrue(many.each > (crew > 8 ? 0.4 : 0.55) * one.each, crew + " builders: " + many.each / one.each);
        }
    }
}
