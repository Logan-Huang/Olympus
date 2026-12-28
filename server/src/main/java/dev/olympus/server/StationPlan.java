package dev.olympus.server;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/**
 * Where a builder should stand next, and what it lays from there. A player picks a place with many open blocks in
 * reach, on the ground or on one pillar beside the wall, lays them from the bottom up and only then moves on. So the
 * way there, the climb and the way down are shared by all blocks laid from it, not paid again for every one of them.
 *
 * <p>Pure: the site is read through {@link Site}. One search looks at no more than {@link #CELLS} open blocks, at the
 * standing places four blocks round them, and works out {@link #LOOKS} of those places in detail, some more when none of
 * those is any good, each at every height of its pillar from which something is in reach. It is an estimate.
 * The crew still checks the way there, and every click, against the world.
 */
final class StationPlan {
    /** Ticks for one block laid, one block walked, one step up a pillar and one step down again. As measured in the yard. */
    static final double PLACE = 2, WALK = 4, UP = 9, DOWN = 10, SETTLE = 20,
            /** To begin a pillar and to take away the last of it, however high it is, and to stop once on the way up. */
            PILLAR = 20, STOP = 6,
            /** Counted for every change of place, so that two places with ten blocks each lose to one with nineteen. */
            PAUSE = 5,
            /** One jump on the spot. Two blocks go in from it, see {@link JumpLay}. */
            JUMP = 14;
    static final int RADIUS = 4, CELLS = 512, LOOKS = 24, MOST = 96;
    /** Stops without a block after which a pillar is not followed any higher. */
    private static final int DRY = 5;
    private static final double EYE = 1.62, REACH = 4.25;
    /** Below, above, north, south, west and east, in the order of the game's directions. */
    private static final int[][] SIDES = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
    static final int ALL = 63;

    interface Site {
        /** An open block this builder has the material for and nobody else is at, or -1. */
        int open(int x, int y, int z);
        /** The same for a block that is laid right after the one it hangs on, by the same builder. */
        default int follows(int x, int y, int z) { return open(x, y, z); }
        /** This open block waits only for the one right under it. */
        boolean waits(int target);
        /** The neighbors that can be clicked for it, one bit for each side. A lying log needs one at its end. */
        int sides(int target);
        /** The side the builder has to look at while clicking, or -1. Stairs turn with the player. */
        int look(int target);
        /** A small number for its material, below 64, and how many of that the builder carries. */
        int item(int target);
        int stock(int item);
        /** A block somebody has seen here. It can be clicked and hides what is behind it. */
        boolean solid(int x, int y, int z);
        /** Ticks for the way to this footing, or a negative number where the builder cannot get to. */
        double way(int x, int y, int z);
        /** The highest pillar the builder can raise there. */
        int climb(int x, int y, int z);
        /** Known empty room where nothing is planned, for a body or a pillar. */
        boolean room(int x, int y, int z);
        /** Somebody else stands here or is on the way. */
        boolean taken(int x, int z);
        /** No click came from these feet a while ago, and nothing near them has changed. */
        default boolean poor(int x, int y, int z) { return false; }
        /** A builder on this footing has room for a jump, and no deep drop beside it. */
        default boolean jumps(int x, int y, int z) { return false; }
    }

    /** Feet of the builder. Spent when nothing more can be laid from there. */
    record Body(int x, int y, int z, boolean spent) {}

    /**
     * Stand at (x, y, z) on a pillar from base, or on the ground when both are the same. Cells in the order they open.
     * @param rate blocks a tick for all that this pillar is good for, up to its best height. This is only the first stop.
     */
    record Station(int x, int base, int y, int z, int[] cells, double ticks, double rate) {
        int height() { return y - base; }
    }

    private final Site site;
    private final int x0, y0, z0, w, h, l;
    /** What is known of a cell of the box: solid or not, room or not, and whether anybody has looked. */
    private final byte[] grid;
    private final int[] opens;
    private final boolean[] laid;
    private final int[] cells;
    private final int[] cx, cy, cz;
    /** {@link Site#waits} and {@link Site#item} for each of the cells, asked once and not at every look from every place. */
    private final boolean[] waits = new boolean[CELLS];
    private final int[] items = new int[CELLS];
    private int count;
    /** Cells of the box laid on paper from one pillar, in that order, and how many blocks of each material that takes. */
    private final int[] order = new int[MOST], spent = new int[64];
    /** Open blocks in reach from every height of every column, by the rough count. */
    private short[] inReach;
    /** How many of the last {@link #work} take a jump. */
    private int jumped;

    private static final byte SOLID = 1, SEEN_SOLID = 2, ROOM = 4, SEEN_ROOM = 8;

    private StationPlan(Site site, int[] lo, int[] hi) {
        this.site = site;
        x0 = lo[0] - RADIUS - 1;
        y0 = lo[1] - RADIUS - 2;
        z0 = lo[2] - RADIUS - 1;
        w = hi[0] - lo[0] + 2 * RADIUS + 3;
        h = hi[1] - lo[1] + 2 * RADIUS + 5;
        l = hi[2] - lo[2] + 2 * RADIUS + 3;
        grid = new byte[w * h * l];
        opens = new int[grid.length];
        laid = new boolean[grid.length];
        Arrays.fill(opens, -1);
        cells = new int[CELLS];
        cx = new int[CELLS];
        cy = new int[CELLS];
        cz = new int[CELLS];
        for (int y = lo[1]; y <= hi[1] && count < CELLS; y++) for (int z = lo[2]; z <= hi[2]; z++)
            for (int x = lo[0]; x <= hi[0] && count < CELLS; x++) {
                int t = site.open(x, y, z);
                if (t < 0) continue;
                opens[index(x, y, z)] = count;
                cells[count] = t;
                waits[count] = site.waits(t);
                items[count] = site.item(t) & 63;
                cx[count] = x;
                cy[count] = y;
                cz[count++] = z;
            }
    }

    private int index(int x, int y, int z) { return ((y - y0) * l + z - z0) * w + x - x0; }

    private boolean inside(int x, int y, int z) {
        return x >= x0 && y >= y0 && z >= z0 && x < x0 + w && y < y0 + h && z < z0 + l;
    }

    private boolean solid(int x, int y, int z) {
        if (!inside(x, y, z)) return site.solid(x, y, z);
        int i = index(x, y, z);
        if ((grid[i] & SEEN_SOLID) == 0) grid[i] |= (byte) (SEEN_SOLID | (site.solid(x, y, z) ? SOLID : 0));
        return (grid[i] & SOLID) != 0;
    }

    private boolean room(int x, int y, int z) {
        int i = index(x, y, z);
        if ((grid[i] & SEEN_ROOM) == 0) grid[i] |= (byte) (SEEN_ROOM | (site.room(x, y, z) ? ROOM : 0));
        return (grid[i] & ROOM) != 0;
    }

    /** Feet heights above and below a block from which it is in reach, for every distance in x and z. */
    private static final int[][] LOW = new int[RADIUS + 1][RADIUS + 1], HIGH = new int[RADIUS + 1][RADIUS + 1],
            /** The highest place from which the eye still reaches the top of the block under it. */
            OVER = new int[RADIUS + 1][RADIUS + 1];
    static {
        for (int dx = 0; dx <= RADIUS; dx++) for (int dz = 0; dz <= RADIUS; dz++) {
            double far = Math.max(0, Math.sqrt(dx * dx + dz * dz) - 0.5);
            double rise = REACH * REACH - far * far;
            LOW[dx][dz] = 1;
            OVER[dx][dz] = -2;
            if (rise < 0 || dx == 0 && dz == 0) continue;
            // The eye may be as far under the middle of the block as over it.
            LOW[dx][dz] = (int) Math.ceil(0.5 - Math.sqrt(rise) - EYE);
            HIGH[dx][dz] = (int) Math.floor(0.5 + Math.sqrt(rise) - EYE);
            double over = REACH * REACH - dx * dx - dz * dz;
            if (over >= 0) OVER[dx][dz] = (int) Math.floor(Math.sqrt(over) - EYE);
        }
    }

    /** The best places round one box of the site, best first, no more than {@code most}. */
    static List<Station> find(Site site, Body body, int[] lo, int[] hi, int most) { return find(site, body, lo, hi, most, more -> { }); }

    /** @param past told when the best places are all poor, with whether there is another one behind them */
    static List<Station> find(Site site, Body body, int[] lo, int[] hi, int most, Consumer<Boolean> past) {
        var plan = new StationPlan(site, lo, hi);
        if (plan.count == 0) return List.of();
        var found = plan.find(body, most, false, past);
        // One block that is hard to get at can hold up a whole wall. Then only those count that can be laid at once.
        return found.isEmpty() ? plan.find(body, most, true, past) : found;
    }

    private record Place(int x, int base, int z, int climb, double way, double rate) {}

    private List<Station> find(Body body, int most, boolean ready, Consumer<Boolean> past) {
        // How many open blocks are in reach from every height of every column: marks where that begins and ends. Once for
        // those whose lower neighbor's top the eye looks down on, once with those that also have a neighbor beside them.
        var sure = new short[w * l * (h + 1)];
        short[] maybe = new short[sure.length], sureFrom = new short[sure.length], maybeFrom = new short[sure.length];
        inReach = new short[sure.length];
        // Those two over the feet, on a block that the eye only looks down on from a jump.
        var leap = new short[sure.length];
        var beside = beside();
        var under = new boolean[count];
        for (int c = 0; c < count; c++) under[c] = (site.sides(cells[c]) & 1) != 0
                && (solid(cx[c], cy[c] - 1, cz[c]) || opens[index(cx[c], cy[c] - 1, cz[c])] >= 0);
        for (int c = 0; c < count; c++) if (!ready || ready(c)) for (int dx = -RADIUS; dx <= RADIUS; dx++) for (int dz = -RADIUS; dz <= RADIUS; dz++) {
            int low = LOW[Math.abs(dx)][Math.abs(dz)], high = HIGH[Math.abs(dx)][Math.abs(dz)], over = OVER[Math.abs(dx)][Math.abs(dz)];
            if (low > high) continue;
            int column = ((cz[c] + dz - z0) * w + cx[c] + dx - x0) * (h + 1);
            boolean top = over >= -1 && under[c];
            if (top) mark(sure, sureFrom, column, cy[c] - 1, cy[c] + over);
            if (top && !beside[c] && cy[c] - JumpLay.UP >= y0) leap[column + cy[c] - JumpLay.UP - y0]++;
            if (beside[c]) mark(maybe, maybeFrom, column, cy[c] + low, cy[c] + high);
            else if (top) mark(maybe, maybeFrom, column, cy[c] - 1, cy[c] + over);
        }
        var places = new ArrayList<Place>();
        for (int z = z0; z < z0 + l; z++) for (int x = x0; x < x0 + w; x++) {
            int column = ((z - z0) * w + x - x0) * (h + 1);
            boolean any = false;
            for (int y = 0; y < h && !any; y++) any = maybe[column + y] > 0;
            if (!any || site.taken(x, z)) continue;
            int base = Integer.MIN_VALUE, climb = 0, below = 0, reach = 0, sureOnes = 0, others = 0;
            double way = 0;
            Place best = null;
            for (int y = y0; y < y0 + h - 1; y++) {
                below += sure[column + y - y0];
                reach += maybe[column + y - y0];
                int leaps = leap[column + y - y0];
                inReach[column + y - y0] = (short) (reach + leaps);
                double walk = site.way(x, y, z);
                if (walk >= 0) {
                    base = y;
                    climb = site.climb(x, y, z);
                    way = x == body.x && z == body.z && y == body.y ? 0 : walk + SETTLE;
                    sureOnes = below;
                    others = reach;
                }
                else if (base != Integer.MIN_VALUE) {
                    if (!room(x, y - 1, z) || !room(x, y, z) || !room(x, y + 1, z)) base = Integer.MIN_VALUE;
                    // Counted once each, at the lowest step they are in reach from.
                    sureOnes += sureFrom[column + y - y0];
                    others += maybeFrom[column + y - y0];
                }
                if (base == Integer.MIN_VALUE || y - base > climb || reach == 0 && (leaps == 0 || y != base) || body.spent && x == body.x && z == body.z && y == body.y) continue;
                double ticks = way + pillar(y - base), rate = Math.max(rate(sureOnes, ticks), rate(others, ticks + SETTLE));
                if (y == base && leaps > 0) rate = Math.max(rate, rate(sureOnes + leaps, ticks + jumps(leaps)));
                if (best == null || best.base != base || rate > best.rate) {
                    if (best != null && best.base != base) places.add(best);
                    best = new Place(x, base, z, climb, way, rate);
                }
            }
            if (best != null) places.add(best);
        }
        places.sort(Comparator.comparingDouble((Place p) -> -p.rate).thenComparingDouble(Place::way));
        var out = new ArrayList<Station>();
        // The rough count knows nothing of what hides a block. So every floor of the house gets its share of the detailed
        // looks, and the last blocks of a corner, seen from few places, get more of them. Few blocks cost little to look at.
        int more = ready || count < 32 ? 8 * LOOKS : 2 * LOOKS;
        for (int pass = 0; pass < 2 && out.isEmpty(); pass++) {
            var share = new int[h];
            for (int i = 0, looks = 0; i < places.size() && looks < (out.isEmpty() ? more : LOOKS); i++) {
                var at = places.get(i);
                // The first of each floor in the first round, all the others in the second.
                if (share[at.base - y0]++ >= LOOKS / 2 == (pass == 0)) continue;
                looks++;
                var best = pillar(at, body);
                if (best != null) out.add(best);
            }
        }
        out.sort(Comparator.comparingDouble((Station s) -> -s.rate()).thenComparingDouble(Station::ticks));
        return best(out, most, past);
    }

    /**
     * The first ones of the list that are not poor. They were cut to so many before anybody asked for that, and with the best six poor the search ended there.
     * From tick 1,000 to 4,000 of nine lodges 21 searches ended like that and 32 found a place. No more questions than it takes to fill the list. With
     * nothing but poor ones it is the best of those, as the answer that there is something and no click for it.
     */
    private List<Station> best(List<Station> all, int most, Consumer<Boolean> past) {
        var good = new ArrayList<Station>(most);
        int before = 0;
        for (var s : all) {
            if (good.size() == most) break;
            if (!site.poor(s.x(), s.y(), s.z())) good.add(s);
            else if (good.isEmpty()) before++;
        }
        if (before >= most || before > 0 && good.isEmpty()) past.accept(!good.isEmpty());
        return !good.isEmpty() ? good : all.size() > most ? List.copyOf(all.subList(0, most)) : all;
    }

    /**
     * Everything one pillar is good for: what is laid at each height on the way up opens the next blocks. A look at one
     * height alone sends a builder up for the biggest patch and leaves the rest to one more pillar for every few blocks.
     */
    private Station pillar(Place at, Body body) {
        int total = 0, stops = 0, dry = 0, column = ((at.z - z0) * w + at.x - x0) * (h + 1) - y0;
        double best = 0;
        Station first = null;
        Arrays.fill(spent, 0);
        for (int y = at.base; y - at.base <= at.climb && y < y0 + h - 2 && dry < DRY; y++) {
            if (y > at.base && !(room(at.x, y - 1, at.z) && room(at.x, y, at.z) && room(at.x, y + 1, at.z))) break;
            if (inReach[column + y] == 0 || body.spent && at.x == body.x && at.z == body.z && y == body.y) continue;
            var found = work(at.x, at.base, y, at.z, total);
            if (found.length == 0) {
                dry++;
                continue;
            }
            dry = 0;
            total += found.length;
            double ticks = at.way + pillar(y - at.base) + (y == at.base ? jumps(jumped) : 0);
            if (first == null) first = new Station(at.x, at.base, y, at.z, found, ticks, 0);
            best = Math.max(best, rate(total, ticks + STOP * stops++));
        }
        for (int k = 0; k < total; k++) laid[order[k]] = false;
        return first == null ? null : new Station(first.x, first.base, first.y, first.z, first.cells, first.ticks, best);
    }

    private static double jumps(int blocks) { return JUMP * ((blocks + 1) / 2); }

    private static double pillar(int height) { return height == 0 ? 0 : PILLAR + (UP + DOWN) * height; }

    private void mark(short[] steps, short[] starts, int column, int from, int to) {
        if (to < y0) return;
        steps[column + Math.max(0, from - y0)]++;
        starts[column + Math.max(0, from - y0)]++;
        steps[column + Math.min(h, to + 1 - y0)]--;
    }

    private static double rate(int cells, double ticks) {
        int n = Math.min(MOST, cells);
        return n / (ticks + PLACE * n + PAUSE);
    }

    /** Nothing has to be laid before this one. */
    private boolean ready(int c) {
        if (waits[c]) return false;
        int sides = site.sides(cells[c]);
        for (int d = 0; d < 6; d++) if ((sides >> d & 1) != 0 && solid(cx[c] + SIDES[d][0], cy[c] + SIDES[d][1], cz[c] + SIDES[d][2])) return true;
        return false;
    }

    /** Open blocks with a standing neighbor beside or over them, or one further along the same open course. */
    private boolean[] beside() {
        var out = new boolean[count];
        var queue = new int[count];
        int end = 0;
        for (int c = 0; c < count; c++) for (int d = 1; d < 6 && !out[c]; d++)
            if ((site.sides(cells[c]) >> d & 1) != 0 && solid(cx[c] + SIDES[d][0], cy[c] + SIDES[d][1], cz[c] + SIDES[d][2])) { out[c] = true; queue[end++] = c; }
        for (int k = 0; k < end; k++) for (int d = 2; d < 6; d++) {
            int next = opens[index(cx[queue[k]] + SIDES[d][0], cy[queue[k]], cz[queue[k]] + SIDES[d][2])];
            // The laid one is on the other side of the next one.
            if (next >= 0 && !out[next] && (site.sides(cells[next]) >> (d ^ 1) & 1) != 0) { out[next] = true; queue[end++] = next; }
        }
        return out;
    }

    /**
     * What can be laid from one place, in an order in which each block has a face to click and none hides the next.
     * @param done laid from lower down on the same pillar. All of it stays marked until the pillar is worked out.
     */
    private int[] work(int x, int base, int y, int z, int done) {
        double ex = x + 0.5, ey = y + EYE, ez = z + 0.5;
        var near = new int[count];
        int n = 0;
        for (int c = 0; c < count; c++) {
            if (Math.abs(cx[c] - x) > RADIUS + 1 || Math.abs(cz[c] - z) > RADIUS + 1 || Math.abs(cy[c] - y) > RADIUS + 2) continue;
            // The builder stands there itself, or on its own pillar.
            if (cx[c] == x && cz[c] == z && cy[c] <= y + 1 || laid[index(cx[c], cy[c], cz[c])]) continue;
            near[n++] = c;
        }
        var out = new int[Math.min(n, MOST - done)];
        int found = 0;
        jumped = 0;
        boolean jumps = y == base && site.jumps(x, y, z), up = false;
        // From the bottom up. A block that opened another one beside or under it is followed by one more round. With nothing left to
        // lay from the ground comes a jump, and after that the ground again.
        for (boolean more = true; found < out.length && (more || jumps && !up); ) {
            up = !more;
            more = false;
            for (int k = 0; k < n && found < out.length; k++) {
                int c = near[k];
                if (c < 0) continue;
                int item = items[c];
                if (spent[item] >= site.stock(item)) { near[k] = -1; continue; }
                if (waits[c] && !standing(cx[c], cy[c] - 1, cz[c])
                        || !(up ? leaps(c, x, base, y, z) : clickable(c, x, base, y, z, ex, ey, ez))) continue;
                if (up) jumped++;
                laid[order[done + found] = index(cx[c], cy[c], cz[c])] = true;
                out[found++] = cells[c];
                spent[item]++;
                near[k] = -1;
                more = true;
            }
        }
        return Arrays.copyOf(out, found);
    }

    /** Whether the top of the block under it shows from the top of a jump. */
    private boolean leaps(int c, int x, int base, int y, int z) {
        if (cy[c] != y + JumpLay.UP || (site.sides(cells[c]) & 1) == 0 || site.look(cells[c]) >= 2 || !standing(cx[c], cy[c] - 1, cz[c])) return false;
        double ex = x + 0.5, ey = y + EYE + JumpLay.TOP, ez = z + 0.5, tx = cx[c] + 0.5, tz = cz[c] + 0.5;
        double dx = tx - ex, dy = cy[c] - ey, dz = tz - ez;
        return dx * dx + dy * dy + dz * dz <= REACH * REACH && clear(ex, ey, ez, tx, cy[c] - 0.02, tz, x, base, y, z);
    }

    private boolean standing(int x, int y, int z) {
        return inside(x, y, z) && laid[index(x, y, z)] || solid(x, y, z);
    }

    private boolean clickable(int c, int px, int base, int py, int pz, double ex, double ey, double ez) {
        int x = cx[c], y = cy[c], z = cz[c];
        int look = site.look(cells[c]);
        if (look >= 2) {
            double dx = x + 0.5 - ex, dz = z + 0.5 - ez;
            // The view must point clearly to that side, or the last step turns the block. Right beside it the corner does, see CornerStep.
            if (SIDES[look][0] * dx + SIDES[look][2] * dz < 1.3 * Math.abs(SIDES[look][0] * dz + SIDES[look][2] * dx))
                return corner(c, look, px, base, py, pz);
        }
        int sides = site.sides(cells[c]);
        for (int d = 0; d < 6; d++) {
            if ((sides >> d & 1) == 0) continue;
            var side = SIDES[d];
            // Middle of the neighbor's face, and the eye on the open side of it.
            double fx = x + 0.5 + side[0] * 0.5, fy = y + 0.5 + side[1] * 0.5, fz = z + 0.5 + side[2] * 0.5;
            double dx = fx - ex, dy = fy - ey, dz = fz - ez;
            if (dx * side[0] + dy * side[1] + dz * side[2] < 0.12 || dx * dx + dy * dy + dz * dz > REACH * REACH
                    || !standing(x + side[0], y + side[1], z + side[2])) continue;
            if (clear(ex, ey, ez, fx - side[0] * 0.02, fy - side[1] * 0.02, fz - side[2] * 0.02, px, base, py, pz)) return true;
        }
        return false;
    }

    /** From the corner of the block beside it, with room for the body there, on the one side that the view goes to. */
    private boolean corner(int c, int look, int px, int base, int py, int pz) {
        int x = cx[c], y = cy[c], z = cz[c], ax = SIDES[look][0], az = SIDES[look][2], sx = x - px, sz = z - pz;
        if (Math.abs(sx) + Math.abs(sz) != 1 || ax * sx + az * sz != 0 || (site.sides(cells[c]) >> look & 1) == 0 || !standing(x + ax, y, z + az)) return false;
        for (int h = py; h < py + 2; h++) if (standing(px - ax, h, pz - az) || standing(px + sx, h, pz + sz) || standing(px + sx - ax, h, pz + sz - az)) return false;
        double ex = px + 0.5 + (sx - ax) * CornerStep.OFF, ey = py + EYE, ez = pz + 0.5 + (sz - az) * CornerStep.OFF;
        // The near half of that face, as the click looks for it as well.
        double tx = x + 0.5 + ax * 0.48 - sx * 0.3, ty = y + 0.5, tz = z + 0.5 + az * 0.48 - sz * 0.3;
        double dx = tx - ex, dy = ty - ey, dz = tz - ez;
        return dx * dx + dy * dy + dz * dz <= REACH * REACH && clear(ex, ey, ez, tx, ty, tz, px, base, py, pz);
    }

    /** Nothing in the way from the eye to this point. Walks from cell to cell, never more than sixteen. */
    private boolean clear(double ex, double ey, double ez, double tx, double ty, double tz, int px, int base, int py, int pz) {
        int x = (int) Math.floor(ex), y = (int) Math.floor(ey), z = (int) Math.floor(ez);
        int gx = (int) Math.floor(tx), gy = (int) Math.floor(ty), gz = (int) Math.floor(tz);
        double dx = tx - ex, dy = ty - ey, dz = tz - ez;
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double stepX = dx == 0 ? 1e9 : Math.abs(1 / dx), stepY = dy == 0 ? 1e9 : Math.abs(1 / dy), stepZ = dz == 0 ? 1e9 : Math.abs(1 / dz);
        double nextX = dx == 0 ? 1e9 : (sx > 0 ? x + 1 - ex : ex - x) * stepX, nextY = dy == 0 ? 1e9 : (sy > 0 ? y + 1 - ey : ey - y) * stepY,
                nextZ = dz == 0 ? 1e9 : (sz > 0 ? z + 1 - ez : ez - z) * stepZ;
        for (int i = 0; i < 16; i++) {
            if (x == gx && y == gy && z == gz) return true;
            if (nextX <= nextY && nextX <= nextZ) { x += sx; nextX += stepX; }
            else if (nextY <= nextZ) { y += sy; nextY += stepY; }
            else { z += sz; nextZ += stepZ; }
            if (x == gx && y == gy && z == gz) return true;
            if (x == px && z == pz && y >= base && y < py || standing(x, y, z)) return false;
        }
        return false;
    }
}
