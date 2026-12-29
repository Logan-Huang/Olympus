package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/** Runs a body with vanilla's motion over small landscapes. What the eyes cannot see from where it stands stays unknown. */
class RunnerTest {
    /** Heights of the ground. A cell that is not named is at zero. */
    private static final class Land {
        final Map<Cell, Double> height = new HashMap<>();
        final Set<Cell> danger = new HashSet<>();
        final Set<Cell> seen = new HashSet<>();
        /** Still water level with its banks. Its surface is a ninth lower, and a low look meets that before the cell it is meant for. */
        final Set<Cell> flush = new HashSet<>();
        /** Leaves of open doors. */
        final Map<Cell, NavigationRoute.Leaf> leaves = new HashMap<>();
        /** Houses of the crew, see {@link Roofs}. */
        final List<Roofs.House> houses = new java.util.ArrayList<>();
        int looks;
        /** Nobody may dig here. */
        boolean fixed;

        Land fill(int x1, int z1, int x2, int z2, double y) {
            for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) height.put(new Cell(x, z), y);
            return this;
        }
        Land lava(int x1, int z1, int x2, int z2) {
            for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) danger.add(new Cell(x, z));
            return this;
        }
        Land water(int x1, int z1, int x2, int z2) {
            for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) flush.add(new Cell(x, z));
            return lava(x1, z1, x2, z2);
        }
        /** Whether a look from here at this height in the middle of the cell meets the water in the cell itself. */
        boolean wet(double x, double eye, double z, Cell cell, double height) {
            if (height > -0.11) return false;
            double part = (eye + 0.11) / (eye - height);
            return cell.equals(new Cell((int) Math.floor(x + (cell.x() + 0.5 - x) * part), (int) Math.floor(z + (cell.z() + 0.5 - z) * part)));
        }
        /** An open door in a wall that is crossed along x, with its leaf on one side. */
        Land door(int x, int z, boolean low) {
            leaves.put(new Cell(x, z), low ? new NavigationRoute.Leaf(x, z, x + 1, z + 3 / 16.0) : new NavigationRoute.Leaf(x, z + 13 / 16.0, x + 1, z + 1));
            return this;
        }
        double at(Cell cell) { return height.getOrDefault(cell, 0.0); }

        boolean visible(double x, double y, double z, Cell cell, double top) {
            double tx = cell.x() + 0.5, tz = cell.z() + 0.5, length = Math.hypot(tx - x, tz - z);
            int steps = (int) Math.ceil(length * 8);
            for (int i = 1; i < steps; i++) {
                double t = i / (double) steps;
                var over = new Cell((int) Math.floor(x + (tx - x) * t), (int) Math.floor(z + (tz - z) * t));
                if (!over.equals(cell) && at(over) > y + (top + 0.01 - y) * t) return false;
            }
            return true;
        }

        /** A side of the column that is turned to the eyes shows at this height. */
        boolean faced(double x, double y, double z, Cell cell, double height) {
            double px = Math.clamp(x, cell.x() + 0.01, cell.x() + 0.99), pz = Math.clamp(z, cell.z() + 0.01, cell.z() + 0.99);
            return px != x && shows(x, y, z, cell, height, px, cell.z() + 0.5) || pz != z && shows(x, y, z, cell, height, cell.x() + 0.5, pz);
        }

        /** As in {@link NavigationTerrain#slopes}. */
        boolean slopes(double x, double y, double z, Cell cell, double from) {
            double dx = cell.x() + 0.5 - x, dz = cell.z() + 0.5 - z, gap = Math.hypot(dx, dz), far = LandRoute.entry(x, z, cell);
            for (double t = far + 0.01; far >= 0.05 && t < far + LandRoute.BEHIND; t += 0.03) {
                double height = y + (from + 0.02 - y) * t / far, ground = at(new Cell((int) Math.floor(x + dx / gap * t), (int) Math.floor(z + dz / gap * t)));
                if (ground >= height) return LandRoute.slope(t - far, from - Math.min(ground, height));
            }
            return false;
        }

        private boolean shows(double x, double y, double z, Cell cell, double height, double tx, double tz) {
            int steps = (int) Math.ceil(Math.hypot(tx - x, tz - z) * 32);
            for (int i = 1; i < steps; i++) {
                double t = i / (double) steps;
                var over = new Cell((int) Math.floor(x + (tx - x) * t), (int) Math.floor(z + (tz - z) * t));
                if (!over.equals(cell) && at(over) > y + (height + 0.01 - y) * t) return false;
            }
            return true;
        }

        Surface look(double x, double y, double z, Cell cell, double from, boolean deep) {
            looks++;
            double top = at(cell), rise = top - from;
            if (rise > 1.001 || rise < (deep ? -3.001 : -1.001) || !visible(x, y + 1.62, z, cell, top)) return Surface.UNKNOWN;
            if (flush.contains(cell)) {
                boolean wet = false;
                for (double offset : deep ? new double[]{0, 1, 0.5, -1.0 / 16, -0.5, -1, -2, -3} : new double[]{0, 1, 0.5, -1.0 / 16, -0.5, -1}) wet |= wet(x, y + 1.62, z, cell, from + offset - 0.005);
                if (!wet) return Surface.UNKNOWN;
            }
            seen.add(cell);
            return danger.contains(cell) ? Surface.DANGER : new Surface(top, true, rise < -1, leaves.get(cell));
        }
    }

    private static final class Walker {
        final Land land;
        double x, y, z, vx, vy, vz, dx, dz, travelled;
        float yaw;
        boolean ground = true, sprinting;
        int ticks, idle, ran, jumps, hop, hang, slow;
        List<Walker> others = List.of();
        final Glances glances = new Glances();
        final Roofs.Round round = new Roofs.Round();
        /** Everybody who shares the planning of a tick. Null for somebody alone. */
        Thinking crew;

        /** People are no longer in the way in this tick, see {@link NavigationTerrain#press}. */
        boolean pressing;

        private boolean steady() {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var cell = new Cell((int) Math.floor(x) + dx, (int) Math.floor(z) + dz);
                if (land.danger.contains(cell) || land.at(cell) < y - 0.6) return false;
            }
            return ground;
        }

        /** Somebody stands in this cell. The one underfoot is always free. */
        private boolean taken(Cell cell) {
            if (cell.x() == (int) Math.floor(x) && cell.z() == (int) Math.floor(z) || cell.distance(x, z) >= 5) return false;
            double soon = NavigationTerrain.soon(cell.distance(x, z));
            for (var other : others) if (!(pressing && steady() && other.steady()) && Math.abs(other.x + soon * other.dx - cell.x() - 0.5) < 0.63 && Math.abs(other.z + soon * other.dz - cell.z() - 0.5) < 0.63) return true;
            return false;
        }

        /** What the navigator does about somebody who comes along the same line. */
        List<NavigationRoute.Step> passRight(double gx, double gz) {
            double dx = gx - x, dz = gz - z, gap = Math.hypot(dx, dz);
            for (var other : others) {
                double turn = Math.toRadians(other.yaw);
                if (!Navigator.Steering.headOn(dx / gap, dz / gap, other.x - x, other.z - z, -Math.sin(turn), Math.cos(turn))) continue;
                var here = new Cell((int) Math.floor(x), (int) Math.floor(z));
                var one = Navigator.Steering.right(here, dx / gap, dz / gap);
                return List.of(new NavigationRoute.Step(one, y), new NavigationRoute.Step(Navigator.Steering.right(one, dx / gap, dz / gap), y));
            }
            return List.of();
        }

        Walker(Land land, double x, double z, float yaw) { this.land = land; this.x = x; this.z = z; this.yaw = yaw; y = land.at(new Cell((int) Math.floor(x), (int) Math.floor(z))); }

        /** Vanilla's order: up or down first, then along the longer way, then the other. */
        private boolean hits(double x, double y, double z) {
            for (int cx = (int) Math.floor(x - 0.3 + 1e-7); cx <= (int) Math.floor(x + 0.3 - 1e-7); cx++)
                for (int cz = (int) Math.floor(z - 0.3 + 1e-7); cz <= (int) Math.floor(z + 0.3 - 1e-7); cz++)
                    if (land.at(new Cell(cx, cz)) > y + 1e-7 || land.leaves.containsKey(new Cell(cx, cz)) && land.leaves.get(new Cell(cx, cz)).blocks(x, z, 0, 0, 0.3 - 1e-7)) return true;
            return false;
        }
        private double floor() {
            double top = -99;
            for (int cx = (int) Math.floor(x - 0.3 + 1e-7); cx <= (int) Math.floor(x + 0.3 - 1e-7); cx++)
                for (int cz = (int) Math.floor(z - 0.3 + 1e-7); cz <= (int) Math.floor(z + 0.3 - 1e-7); cz++)
                    if (land.at(new Cell(cx, cz)) <= y + 1e-7) top = Math.max(top, land.at(new Cell(cx, cz)));
            return top;
        }

        Runner.State step(Runner runner, double gx, double gy, double gz, boolean mayRun, int budget) {
            var body = new Course.Body(x, y, z, vx, vz, vy, yaw, ground, sprinting);
            pressing = false;
            var move = runner.tick(body, new RoutePlan.Ground() {
                @Override public void press() { pressing = true; }
                final Map<Cell, Surface> known = new HashMap<>();
                /** As in {@link Navigator}: what was seen a moment ago counts, people are looked for each time. */
                private boolean roof(Cell cell) { return round.closed().stream().anyMatch(house -> house.over(cell.x() + 0.5, land.at(cell), cell.z() + 0.5)); }
                @Override public Surface at(Cell cell) {
                    if (taken(cell) || roof(cell)) return Surface.UNKNOWN;
                    var seen = glances.recall(cell, cell.distance(x, z), y, ticks);
                    if (seen != null) return seen;
                    return known.computeIfAbsent(cell, c -> {
                        var floor = land.look(x, y, z, c, y, gy < y - 1);
                        glances.keep(c, floor, y, ticks);
                        return floor;
                    });
                }
                @Override public double eyes() { return y + 1.62; }
                @Override public boolean fixed(Cell cell, double y) { return land.fixed; }
                @Override public boolean slopes(Cell cell, double from) { return land.slopes(x, y + 1.62, z, cell, from); }
                @Override public boolean met(Cell cell, double y) { return taken(cell); }
                @Override public boolean company() { return others.stream().anyMatch(other -> Math.hypot(other.x - x, other.z - z) < 8.5); }
                @Override public int share(int budget) { return crew == null ? budget : crew.share(ticks, budget); }
                @Override public boolean far() { return crew == null || crew.far(ticks); }
                @Override public LandRoute.Look across(Cell cell, double from) {
                    if (taken(cell)) return LandRoute.Look.taken(new Surface(land.at(cell), true));
                    var floor = land.look(x, y, z, cell, from, true);
                    if (floor.usable() && roof(cell)) return LandRoute.Look.BARRIER;
                    if (floor == Surface.DANGER) return LandRoute.Look.HAZARD;
                    if (floor.usable()) return LandRoute.Look.floor(floor);
                    // As in {@link NavigationTerrain#awash}.
                    if (land.flush.contains(cell) && land.visible(x, y + 1.62, z, cell, 0)) return land.wet(x, y + 1.62, z, cell, from - 0.14) ? LandRoute.Look.HAZARD : LandRoute.Look.BELOW;
                    return land.at(cell) - from > 1 && (land.visible(x, y + 1.62, z, cell, from + 1) || cell.distance(x, z) <= NavigationTerrain.FACES && land.at(cell) - from >= 2
                            && land.faced(x, y + 1.62, z, cell, from + 0.5) && land.faced(x, y + 1.62, z, cell, from + 1.5)) || land.at(cell) - from < -3.1 && land.visible(x, y + 1.62, z, cell, from - 3.4) ? LandRoute.Look.BARRIER
                            : land.at(cell) < from && land.visible(x, y + 1.62, z, cell, from) ? LandRoute.Look.BELOW : LandRoute.Look.UNSEEN;
                }
            }, mayRun, false, true, budget, true, null);
            ticks++;
            double px = 0, pz = 0;
            boolean jump = false;
            if (move.order() != null) {
                var order = move.order();
                yaw = Heading.walking(yaw, 0, order.dx(), order.dy(), order.dz(), !ground).yaw();
                px = order.push().x();
                pz = order.push().z();
                double off = Math.abs(Heading.difference((float) Math.toDegrees(Math.atan2(-px, pz)), yaw));
                boolean pushed = Math.hypot(px, pz) > 0;
                sprinting = pushed && off <= 45 && (ground ? order.run() : sprinting);
                jump = order.jump();
            } else sprinting = false;
            double accel = ground ? sprinting ? 0.1274 : 0.098 : sprinting ? 0.0255 : 0.0196, keep = ground ? 0.546 : 0.91;
            if (jump && ground) {
                vy = 0.42;
                jumps++;
                if (sprinting) { vx -= 0.2 * Math.sin(Math.toRadians(yaw)); vz += 0.2 * Math.cos(Math.toRadians(yaw)); }
            }
            vx += px * accel;
            vz += pz * accel;
            double floor = floor(), dy = vy;
            boolean lands = vy <= 0 && y + vy <= floor;
            if (lands) dy = floor - y;
            y += dy;
            if (lands) vy = 0;
            double fromX = x, fromZ = z;
            boolean first = Math.abs(vx) >= Math.abs(vz);
            for (int axis = 0; axis < 2; axis++) {
                boolean alongX = first == (axis == 0);
                double nx = alongX ? x + vx : x, nz = alongX ? z : z + vz;
                if (hits(nx, y, nz)) {
                    // Up a step of at most six tenths without a jump.
                    if ((ground || lands) && !hits(nx, y + 0.6, nz)) {
                        double top = y;
                        for (double h = 0; h <= 0.6; h += 1.0 / 16) if (hits(nx, y + h, nz)) top = y + h + 1.0 / 16;
                        y = top;
                        x = nx; z = nz;
                    } else if (alongX) vx = 0; else vz = 0;
                } else { x = nx; z = nz; }
            }
            double moved = Math.hypot(x - fromX, z - fromZ);
            travelled += moved;
            dx = x - fromX;
            dz = z - fromZ;
            vx *= keep;
            vz *= keep;
            vy = (vy - 0.08) * 0.98;
            ground = lands;
            if (sprinting) ran++;
            else if (ground) slow++;
            else hop++;
            if (!ground && moved < 0.06) hang++;
            if (ground && Math.hypot(vx, vz) < 0.03) idle++;
            // No foot on a hazard.
            for (int cx = (int) Math.floor(x - 0.3); cx <= (int) Math.floor(x + 0.3); cx++)
                for (int cz = (int) Math.floor(z - 0.3); cz <= (int) Math.floor(z + 0.3); cz++)
                    assertTrue(!land.danger.contains(new Cell(cx, cz)), "touched a hazard at " + x + " " + z + " after " + ticks);
            if (ground) assertTrue(land.seen.contains(new Cell((int) Math.floor(x), (int) Math.floor(z))) || ticks < 3, "stands on unseen ground");
            return move.state();
        }
    }

    private static final boolean TRACE = Boolean.getBoolean("runner.trace");

    private static Walker go(String name, Land land, double x, double z, float turned, double gx, double gz, double radius, boolean wide, int limit) {
        double gy = land.at(new Cell((int) Math.floor(gx), (int) Math.floor(gz)));
        var walker = new Walker(land, x + 0.5, z + 0.5, (float) Math.toDegrees(Math.atan2(-(gx - x), gz - z)) + turned);
        var runner = new Runner(gx + 0.5, gy, gz + 0.5, radius, wide);
        double lowest = walker.y, top = walker.y;
        while (Math.hypot(gx + 0.5 - walker.x, gz + 0.5 - walker.z) > radius || !walker.ground || Math.abs(walker.y - gy) > 0.6) {
            // What the navigator does about houses, see Navigator#pace.
            if (walker.ground && walker.round.look(walker.ticks, () -> land.houses, walker.x, walker.y, walker.z, gx + 0.5, gy, gz + 0.5))
                runner = new Runner(gx + 0.5, gy, gz + 0.5, radius, wide);
            var state = walker.step(runner, gx + 0.5, gy, gz + 0.5, true, 3);
            if (walker.ground && walker.round.opens(walker.ticks, state == Runner.State.NO_WAY, runner.land(walker.x, walker.z))) {
                System.out.printf("OPEN %s after %d%n", name, walker.ticks);
                runner = new Runner(gx + 0.5, gy, gz + 0.5, radius, wide);
                continue;
            }
            if (TRACE) System.out.printf("%s t=%d at=%.2f,%.2f,%.2f v=%.3f,%.3f yaw=%.0f %s%s way=%d%s%n", name, walker.ticks, walker.x, walker.y, walker.z, walker.vx, walker.vz,
                    walker.yaw, walker.sprinting ? "run" : "walk", walker.ground ? "" : " air", runner.course().size(), runner.searching() ? " searching" : "");
            assertEquals(Runner.State.GOING, state, name + " at " + walker.x + " " + walker.y + " " + walker.z + " after " + walker.ticks);
            if (!walker.ground) top = Math.max(top, walker.y);
            else {
                assertTrue(top - walker.y < 3.01, "fell " + (top - walker.y));
                top = walker.y;
            }
            assertTrue(walker.ticks < limit, name + " is still at " + walker.x + " " + walker.y + " " + walker.z + ", " + walker.jumps + " jumps");
        }
        System.out.printf("RUN %s wide=%s ticks=%d way=%.1f idle=%d running=%.2f jumps=%d looks=%d slow=%d hop=%d hang=%d%n", name, wide, walker.ticks, walker.travelled, walker.idle,
                walker.ran / (double) walker.ticks, walker.jumps, land.looks, walker.slow, walker.hop, walker.hang);
        return walker;
    }

    private static int hash(int x, int z) {
        int h = x * 73856093 ^ z * 19349663;
        h ^= h >>> 13;
        return Math.floorMod(h * 0x5bd1e995, 1 << 20);
    }

    /** Eighty wide and forty across, as in the scene of the server, with the body on one side and the goal on the other. */
    private static Land lake(boolean closed) {
        var lake = new Land().water(160, 10, 240, 49);
        return closed ? lake.fill(159, -8, 159, 64, 4).fill(241, -8, 241, 64, 4).fill(160, -8, 240, -8, 4) : lake;
    }

    /** Ticks until the body is back at the water for a swim. Zero when it gets round first. */
    private static int swimsAfter(Land lake, double x) {
        double gx = 200.5, gz = 56.5;
        var walker = new Walker(lake, x, 4.5, 0);
        var runner = new Runner(gx, 0, gz, 2.5, true);
        var shore = new Shore();
        for (int tick = 0; tick < 1200; tick++) {
            if (Math.hypot(gx - walker.x, gz - walker.z) <= 2.5) return 0;
            assertEquals(Runner.State.GOING, walker.step(runner, gx, 0, gz, true, 14), "after " + tick);
            double gap = Math.hypot(gx - walker.x, gz - walker.z), land = runner.land(walker.x, walker.z), slant = gap / (gz - walker.z);
            if (land == 0) continue;
            // The far bank is at 50, and only somebody at the water sees the crossing.
            if (shore.looks(land, gap, tick) && walker.z > 6 && walker.z < 10 && walker.x > 161 && walker.x < 240)
                shore.note(new Shore.Stand(walker.x, 0, walker.z, 40 * slant, 50, 6.5 * slant));
            var stand = shore.worth(walker.x, walker.z, land);
            if (stand != null) return tick + (int) (Math.hypot(walker.x - stand.x(), walker.z - stand.z()) / 0.28);
        }
        throw new AssertionError("neither round the lake nor into it");
    }

    /** A house of 26 by 14 with a gable roof beside a bank as high as its eaves. From the bank the ground slopes down only in the east. */
    private static Land underABank(int slope) {
        var land = new Land();
        for (int z = 0; z < 14; z++) land.fill(0, z, 25, z, 8 + Math.min(z, 13 - z));
        land.fill(-40, 14, 70, 60, 8);
        for (int i = 0; i < 8; i++) land.fill(28 + i * slope, 14, 27 + (i + 1) * slope, 60, 8 - i);
        land.fill(28 + 8 * slope, 14, 90, 60, 0);
        return land;
    }

    /** The same house between two banks as high as its eaves, which end in the air on all sides. A bridge joins them unless its place is 0. */
    private static Land betweenBanks(int west, int east, int deep, int bridge) {
        var land = new Land();
        for (int z = 0; z < 14; z++) land.fill(0, z, 25, z, 8 + Math.min(z, 13 - z));
        land.fill(west, 14, east, 14 + deep, 8).fill(west, -1 - deep, east, -1, 8);
        if (bridge != 0) land.fill(bridge, 0, bridge + 2, 13, 8);
        land.houses.add(new Roofs.House(0, 0, 26, 14, 0));
        return land;
    }

    @Test void getsBehindAHouseWithADoorInFront() {
        // 26 by 14 on a floor one block high. The doorway is two wide, and there is none at the back. One look into the hall shows that.
        for (int door : new int[]{12, 5, 19}) {
            var house = new Land().fill(0, 0, 25, 13, 6).fill(1, 1, 24, 12, 1).fill(door, 0, door + 1, 0, 1);
            for (int[] way : new int[][]{{20, -5, 3, 18}, {23, -5, 5, 20}, {20, -2, 8, 19}, {12, -4, 12, 18}, {2, -6, 20, 17}, {13, -10, 16, 22}}) {
                int ticks = go("hall" + door, house, way[0], way[1], 0, way[2], way[3], 1.2, true, 900).ticks;
                assertTrue(ticks < 400, "door at " + door + " from " + way[0] + "," + way[1] + " in " + ticks);
            }
        }
    }

    @Test void leavesAHouseThatIsOpenInFront() {
        // Three walls and no fourth. At the end of a side wall the body stood for 100 ticks, half a block to and fro, and gave up.
        for (int[] size : new int[][]{{26, 15}, {34, 20}, {12, 18}}) for (int from : new int[]{0, -6, 5}) for (int to : new int[]{0, 7, -7}) {
            int west = -size[0] / 2, north = -size[1] / 2;
            var house = new Land().fill(west - 1, north, west + size[0] - 2, north + size[1] - 1, 3).fill(west, north + 1, west + size[0] - 3, north + size[1] - 1, 0);
            go("open" + size[0], house, from, 24, 180, to, -24, 2.5, true, 900);
        }
    }

    @Test void goesOverTheRoofWhenNoWayLeadsRound() {
        for (int[] way : new int[][]{{12, 18, 12, -4}, {22, 20, 5, -5}, {3, 25, 20, -10}}) {
            var walker = go("betweenTheBanks", betweenBanks(-6, 32, 12, 0), way[0], way[1], 0, way[2], way[3], 2, true, 1500);
            assertTrue(walker.jumps > 0, "the roof is the only way");
            // With one at the end of the banks it is found, and the roof stays closed.
            for (int bridge : new int[]{28, -5}) {
                walker = go("overTheBridge" + bridge, betweenBanks(-6, 32, 12, bridge), way[0], way[1], 0, way[2], way[3], 2, true, 400);
                assertEquals(0, walker.jumps, "nobody climbs the roof");
            }
        }
    }

    @Test void doesNotGoOverTheRoofOfTheHouse() {
        for (int slope = 1; slope <= 2; slope++) {
            var land = underABank(slope);
            land.houses.add(new Roofs.House(0, 0, 26, 14, 0));
            // Over the roof the first took more than 1,100 ticks and the second gave up on the eaves.
            for (int[] way : new int[][]{{20, 20, 5, -5}, {24, 16, 2, -3}}) {
                int ticks = go("besideTheHouse" + slope, land, way[0], way[1], 0, way[2], way[3], 2, true, 2000).ticks;
                assertTrue(ticks < 500, "in " + ticks);
            }
        }
    }

    @Test void swimsWhenNoWayLeadsRoundTheLake() {
        for (double x : new double[]{200.5, 170.5, 230.5}) {
            int tick = swimsAfter(lake(true), x);
            assertTrue(tick > 0 && tick < 400, "after " + tick);
        }
        // Open at both ends it is quicker to run round, as far as the plan knows.
        for (double x : new double[]{200.5, 170.5}) assertEquals(0, swimsAfter(lake(false), x));
    }

    /** The ground east of the spawn of world 4 from -135, -26 on, in blocks over 56: hills around a cleft of thirty blocks. Everything deeper is 0. */
    private static final String[] CLEFT = {
            "9999aaaaaaaaaaabaaaaaaaaaaaa87777777777777777777777",
            "999aaaaaaaaaaaabbbbbbbaaaaaa97777777777777777777777",
            "9aaaaaaaaaaaaaabbbbbbbbaaaaa97777777777777777777777",
            "aaaaaaaaaaaaaabbbbbbbbaaaaaa98777777777777777777777",
            "aaaaaaaaaaaaaabbbbbbbaaaaaaaa9877777888877777777777",
            "aaaaaaaaaaaaaabbbbaaaaaaaaaaaa9999999aaa99877777777",
            "baaaaaaaaaaaaabbbaaaaaaaaaaaaaaaaaaaabbcbba97777777",
            "bbbbbbaaaaaabbbbbaaaaaaaaaaaaaaaaaabbbccccbb7777777",
            "cbbbbbbbbbbbbbbbbaaaaaaaaaaaaaaaabbbcccdcccc9bbbbbb",
            "ccccbbbbbbbbbbbbbaa99aaaaaaaaaaabbbcccddddddabbbbbb",
            "ccccccccbbbbbbbbba9999aaaaaaaaaabbcdddddeiiicbbbbbb",
            "ddccccccccccbbbbaa93399aaaaaaaaabbcdddddiiliibbbbbb",
            "dddddccccccccbba990322999aaaaaaabbccddddilllibbbbbb",
            "dddddddcddddccb90001122999aaaaaabbccddddiiliibbbbbb",
            "eedddddddddedca000011122399aaaaabbcccdddciii7bbbbbb",
            "eeeeeedddeeedcb00000001122999aaabbbcccddcba97bbbbbb",
            "eeeeeeeeeeeeedb000000001122999aaabbccccdcbba7bbbbbb",
            "eeeeeefffeeeedb0000000000112299aabbbccccccbb7777777",
            "ffffffffffffedc00000000000112299aabbccccccbb7777777",
            "fffffffffffeedb000000000000112299aabbccccccc9777777",
            "ffffffffffeedcb1000000000000011339abbccccccca777777",
            "ffffffffffeddca1000000000000111129aabbcccdddb777777",
            "ffffffffffebba930000000000000000109abbccddddc977777",
            "ffffffffffeccbba0000000000000000009abbccddddca77777",
            "ffffffffffeddccba000000000000000009abbcccdddcba7777",
            "fffffffffffedddcba00000000000000009abbcccddddcba777",
            "fffffffgfffeeeddcb90000000000000009abbcccddddddca77",
            "ffffffggfffeeeeedcb9000000000000009abbcccddddddda77",
            "fffffgggfffffeeeedcb900000000000009abbcccddddddda77",
            "fffffggggfffffffeedcb90000000000009abbcccdddddddb77",
            "fffffggggffffffffeedcb9000000000009abbcccdddddddb77",
            "fffffggggffffffffeeddcb900000000009abbcccdddddddb77",
            "fffffgggggffffffffeeddcb90000000009abbcccdddddddb77",
            "ffffffggggggffffffeeeddc99000000002abbcccdddddddb97",
            "ffffffgggggggffffffeeeddcb900000003abbcefeddddddb97",
            "fffffffggggggfffffffeeefffa90000004abbehhheddddeee7",
            "ffffffffgggggffffffffegijigcc000005abbfhjhfdddeikie",
            "ffffffffgggggfffffffffilmlifgfd00059bbehhhedddfknjf",
            "fffffffffgggggffffffffjmomiiiifc0029bbcefeddddeikie",
            "ffffffffffggggffffffffilmlijljg00009bbccdggddcceebb",
            "ffffffffffggggggfffffffijigiiifc0099abchijihdcccbba",
            "ffffffffffgggggggfffffffgggfgfdb9999abcilllidccbbad",
            "fffffffffffggggggfffffffggfffeeda999abcilnljgccbaae",
            "fffffffffffggggggffffffffeeeddcbaa99ddgillligccbaad",
            "fffffffffffggggggfiifffffeeeddcbba9eghghiiihdccbbaa",
            "fffffffffffgggggilmlfffffeeeeddcbadgjkjggggddccbba9",
            "fffffffffffgggggimpliffffeeeeffccbdhkmkhdddddccbba9",
            "fffffffffffffgggilmlifffeeeegihigbagjjjgdddddccbba9",
            "ffffffffffffffggfffiffffeeefiklkhbaeghgedddddccbba9",
            "fffffffffffffffgffffffffeeefiknlifa0dbdccddddcccbaa",
            "fffffffffffffffffffffffeeeefiklkiba09bbccddddcccbaa",
            "ffffffffffffffffffffffffeeeeghiigba0aabcccdddccbbaa",
            "efgggffffffffffggfffffffeeeegfffcba0aabcccddcccbbba",
    };

    private static Land cleft() {
        var land = new Land();
        for (int z = 0; z < CLEFT.length; z++) for (int x = 0; x < CLEFT[z].length(); x++) land.height.put(new Cell(x, z), (double) Character.digit(CLEFT[z].charAt(x), 36));
        return land;
    }

    /** Where somebody ends who wants to go there, and whether they got there. */
    private static Walker goes(Land land, double x, double z, double gx, double gy, double gz, int limit) {
        var walker = new Walker(land, x, z, 0);
        var runner = new Runner(gx, gy, gz, 2, true);
        for (var state = Runner.State.GOING; state == Runner.State.GOING && walker.ticks < limit && Math.hypot(gx - walker.x, gz - walker.z) > 2; )
            state = walker.step(runner, gx, gy, gz, true, 14);
        return walker;
    }

    @Test void goesRoundACliffAndNotOntoItsLedge() {
        // Two of the crew stood on it for 32,000 ticks: two blocks up behind them, twenty-six down before them, and nobody may dig that near to the spawn.
        for (int[] from : new int[][]{{21, 32}, {20, 30}, {15, 28}, {12, 34}, {25, 35}, {10, 20}}) {
            var walker = goes(cleft(), from[0] + 0.5, from[1] + 0.5, 42.5, 7, 19.5, 900);
            System.out.printf("CLEFT from %d,%d in %d at %.1f %.1f %.1f%n", from[0], from[1], walker.ticks, walker.x, walker.y, walker.z);
            assertTrue(Math.hypot(42.5 - walker.x, 19.5 - walker.z) <= 2 && walker.ticks < 700, from[0] + "," + from[1] + " after " + walker.ticks + " at " + walker.x + " " + walker.y + " " + walker.z);
        }
    }

    @Test void jumpsOnALedgeThatLeadsNowhereOnlyWhereSomebodyMayDig() {
        // A room open to the east, a ledge two blocks lower and twelve down behind that.
        for (boolean fixed : new boolean[]{false, true}) {
            var land = new Land().fill(-6, -6, 0, 6, 16).fill(-5, -5, 0, 5, 12).fill(1, -6, 1, 6, 10);
            land.fixed = fixed;
            var walker = goes(land, -2.5, 0.5, 12.5, 0, 0.5, 900);
            assertEquals(fixed ? 12 : 10, walker.y, "fixed " + fixed + " after " + walker.ticks + " at " + walker.x + " " + walker.z);
            assertTrue(walker.ticks < 400, "in " + walker.ticks);
            // A slope behind the ledge shows itself over the edge.
            for (int i = 0; i < 10; i++) land.fill(2 + i, -6, 2 + i, 6, 9 - i);
            walker = goes(land, -2.5, 0.5, 14.5, 0, 0.5, 200);
            assertTrue(walker.x > 12 && walker.ticks < 90, "fixed " + fixed + " after " + walker.ticks + " at " + walker.x + " " + walker.z);
        }
    }

    /** Ticks until the body is within the radius of the goal and on its height. */
    private static int reaches(Land land, double x, double z, double gx, double gy, double gz, double radius) { return reaches(land, x, z, gx, gy, gz, radius, true); }

    private static int reaches(Land land, double x, double z, double gx, double gy, double gz, double radius, boolean wide) {
        var walker = new Walker(land, x, z, 0);
        var runner = new Runner(gx, gy, gz, radius, wide);
        while (Math.hypot(gx - walker.x, gz - walker.z) > radius || Math.abs(gy - walker.y) > NavigationRoute.verticalTolerance(radius) || !walker.ground) {
            assertEquals(Runner.State.GOING, walker.step(runner, gx, gy, gz, true, 14), walker.x + " " + walker.y + " " + walker.z + " after " + walker.ticks);
            assertTrue(walker.ticks < 400, "never there");
        }
        return walker.ticks;
    }

    @Test void doesNotGiveUpBecauseItsOwnBlockHidesACliff() {
        // A wall ahead and a cliff at the back. From the far side of the cell nobody sees how deep it is there, and the way leads along it.
        var hill = new Land().fill(0, -20, 20, 20, 8).fill(2, -3, 2, 3, 10);
        for (double stand : new double[]{0.3, 0.5, 0.7, 0.9, 0.98}) for (int z = -2; z <= 2; z++)
            assertTrue(reaches(hill, stand, z + 0.5, 10.5, 8, 0.5, 1.5) < 90, stand + " " + z);
    }

    @Test void doesNotStandForeverACentimetreShortOfTheGoal() {
        // A block is a hand's breadth ahead, so there is no room for one press of a key on the straight line.
        assertTrue(reaches(new Land().fill(1, -4, 1, 4, 1), 0.59, 0.5, 1.596, 0, 0.5, 1) < 60);
    }

    @Test void looksForTheStairsUnderAGoalThatIsHighAbove() {
        // The top is right ahead, and so close that the line below it is open as far as it matters. The only stairs lie to the side.
        for (int high = 4; high <= 6; high++) for (int side : new int[]{6, 16}) {
            var ledge = new Land().fill(3, -20, 12, 30, high);
            for (int step = 1; step < high; step++) ledge.fill(2, side + step, 2, side + step, step);
            ledge.fill(2, side + high, 2, side + high + 2, high - 1);
            assertTrue(reaches(ledge, 0.5, 0.5, 3.5, high, 0.5, 2.5) < 200);
        }
    }

    @Test void climbsToATrunkOnTopOfABank() {
        // One block up for each one along, three wide, with a meadow on both sides and the trunk on top.
        for (int away = 0; away <= 1; away++) for (boolean wide : new boolean[]{true, false}) {
            var bank = new Land().fill(-1, 0, 1, 2, 10).fill(0, 0, 0, 0, 14);
            for (int step = 1; step <= 9; step++) bank.fill(-1, step - 10, 1, step - 10, step);
            assertTrue(reaches(bank, 0.5, -11.5 - away, 0.5, 10, 0.5, 1.65, wide) < 120, away + " " + wide);
        }
    }

    @Test void leavesATongueOfLandInALake() {
        for (int half : new int[]{4, 7, 10}) for (int length : new int[]{25, 40}) for (boolean wall : new boolean[]{false, true}) {
            var lake = new Land().water(-half, 10, half, 10 + length);
            for (int x = -1; x <= 1; x++) for (int z = 10; z < 28; z++) {
                lake.danger.remove(new Cell(x, z));
                lake.flush.remove(new Cell(x, z));
            }
            // With a wall on one side only the other side leads round.
            if (wall) lake.fill(half + 1, -12, half + 1, 14 + length, 4);
            go("tongue" + half + "," + length + "," + wall, lake, 0, -2, 0, 0, 16 + length, 2.5, true, 900);
        }
    }

    @Test void runsStraightAcrossOpenGround() {
        for (float turned : new float[]{0, 90, 180}) {
            var walker = go("open" + (int) turned, new Land(), 0, 0, turned, 20, 7, 0.28, true, 100);
            assertTrue(walker.travelled < 21.6 && walker.ran > 60, walker.travelled + " " + walker.ran);
        }
        assertTrue(go("short", new Land(), 0, 0, 180, 4, 0, 0.28, true, 40).ticks <= 21);
    }

    @Test void goesRoundAnUnfinishedHouseThatIsOpenOnThisSide() {
        int ticks = 0;
        for (int x : new int[]{0, -8, 8, -20}) {
            var house = new Land().fill(-14, -7, 11, -7, 3).fill(-14, -7, -14, 7, 3).fill(11, -7, 11, 7, 3);
            ticks += go("house" + x, house, x, 24, 0, 0, -24, 2.5, true, 900).ticks;
        }
        System.out.printf("HOUSES ticks=%d%n", ticks);
    }

    @Test void goesRoundAWallWithoutFeelingItsWayAlong() {
        for (boolean wide : new boolean[]{true, false}) go("wall", new Land().fill(12, -7, 12, 7, 2), 0, 0, 0, 24, 0, 1, true, 150);
        go("slalom", new Land().fill(6, -6, 6, 2, 2).fill(12, -2, 12, 6, 2).fill(18, -6, 18, 2, 2), 0, 0, 0, 26, 0, 1, true, 200);
        go("pocket", new Land().fill(4, -4, 4, 4, 2).fill(-4, -4, 4, -4, 2).fill(-4, 4, 4, 4, 2), 0, 0, 0, 16, 0, 1, true, 250);
        go("corner", new Land().fill(3, -2, 5, 1, 2), 0, 0, 0, 8, 0, 0.28, true, 80);
        go("corner", new Land().fill(3, -2, 5, 1, 2), 0, 0, 0, 8, 0, 0.28, false, 80);
    }

    @Test void turnsToTheEndOfARavineThatItSees() {
        // Eight wide, twelve deep. One end is in view, the other is not.
        int ticks = 0, limit = 0;
        for (int end : new int[]{6, 10, 16, 20}) for (int side : new int[]{-1, 1}) for (int z : new int[]{0, 5 * side}) {
            var ravine = new Land().fill(16, side > 0 ? -90 : -end, 23, side > 0 ? end : 90, -12);
            ticks += go("ravine" + end * side + "," + z, ravine, 35, 0, 0, 0, z, 2.5, true, 700).ticks;
            limit += 2 * end + 40;
        }
        System.out.printf("RAVINES ticks=%d shortest=%d%n", ticks, (int) (limit / 0.28));
    }

    @Test void findsTheWayDownIntoASiteThatIsCutIntoAHill() {
        // The hill rises one in three towards z -60, the site is 28 by 16 and level with its foot. It is open on that side only.
        var hill = new Land();
        for (int z = -60; z <= 14; z++) hill.fill(-60, z, 90, z, Math.min(9, (14 - z + 2) / 3));
        hill.fill(0, 0, 27, 15, 0);
        int ticks = 0;
        for (int[] way : new int[][]{{24, -2, 25, 3}, {14, -3, 13, 4}, {3, -8, 5, 2}, {30, 3, 24, 5}})
            ticks += go("site" + way[0] + "," + way[1], hill, way[0], way[1], 0, way[2], way[3], 2.5, true, 900).ticks;
        System.out.printf("SITES ticks=%d%n", ticks);
    }

    @Test void runsUpAndDownSteps() {
        var stairs = new Land();
        for (int k = 1; k <= 6; k++) stairs.fill(3 * k, -2, 30, 2, k);
        for (boolean wide : new boolean[]{true, false}) {
            go("stairs", stairs, 0, 0, 0, 27, 0, 1, wide, 200);
            go("down", stairs, 27, 0, 0, -4, 0, 1, wide, 250);
            var steep = new Land();
            for (int k = 1; k <= 6; k++) steep.fill(3 + k, -2, 30, 2, k);
            go("steep", steep, 0, 0, 0, 14, 0, 0.28, wide, 200);
            go("steepdown", steep, 14, 0, 0, 0, 0, 0.28, wide, 200);
        }
        // The hillside of the walking bench. One of its steps is two blocks high.
        var terraces = new Land();
        int[] heights = {1, 2, 3, 5, 6};
        for (int k = 0; k < heights.length; k++) terraces.fill(3 * (k + 1), -2, 30, 2, heights[k]);
        go("terraces", terraces, 28, 0, 0, -4, 0, 1, true, 145);
        var narrow = new Land();
        for (int k = 0; k < 5; k++) narrow.fill(k, 0, k, 0, 4 - k);
        narrow.fill(-1, 0, -1, 0, 4).fill(-1, -1, 5, -1, 6).fill(-1, 1, 5, 1, 6).fill(-2, 0, -2, 0, 6);
        go("shaft", narrow, 0, 0, 0, 6, 0, 0.28, false, 100);
        go("shaftup", narrow, 6, 0, 0, 0, 0, 0.28, false, 150);
    }

    @Test void findsItsWayThroughAWoodAndOverBumps() {
        var pillars = new Land();
        for (int x = 3; x <= 31; x++) for (int z = -5; z <= 5; z++) if (hash(x + 120, z + 80) % 6 == 0) pillars.fill(x, z, x, z, 2);
        go("pillars", pillars, 0, 0, 0, 34, 0, 1, true, 300);
        var bumps = new Land();
        for (int x = 3; x <= 27; x++) for (int z = -3; z <= 3; z++) if (hash(x + 120, z + 120) % 5 == 0) bumps.fill(x, z, x, z, 1);
        for (boolean wide : new boolean[]{true, false}) go("bumps", bumps, 0, 0, 0, 30, 0, 1, wide, 300);
    }

    @Test void keepsOffLavaAndEdges() {
        for (boolean wide : new boolean[]{true, false}) {
            go("lava", new Land().lava(8, -1, 10, 1).lava(19, -1, 22, 1), 0, 0, 0, 30, 0, 1, wide, 200);
            go("bridge", new Land().fill(-3, -3, 30, 3, 5).fill(6, -3, 14, -1, 0).fill(6, 1, 14, 3, 0), 0, 0, 0, 20, 0, 0.28, wide, 200);
            go("ledge", new Land().fill(-3, -9, 12, 9, 5).fill(5, -2, 9, 9, 0), 0, 0, 0, 12, 0, 0.28, wide, 200);
        }
    }

    /** Danger on every side, one or two cells off. Whoever has nowhere to go says so and touches none of it. */
    @Test void staysInARingOfDanger() {
        for (int off = 1; off <= 3; off++) for (int turned = 0; turned < 360; turned += 45) for (boolean wide : new boolean[]{true, false}) {
            var land = new Land().lava(-off, -off, off, -off).lava(-off, off, off, off).lava(-off, -off, -off, off).lava(off, -off, off, off);
            var walker = new Walker(land, 0.5, 0.5, turned);
            var runner = new Runner(6.5, 0, 0.5, 0.6, wide);
            var state = Runner.State.GOING;
            while (state == Runner.State.GOING && walker.ticks < 200) state = walker.step(runner, 6.5, 0, 0.5, true, 3);
            assertTrue(state != Runner.State.GOING, "still trying after " + walker.ticks + " wide=" + wide + " off=" + off);
        }
    }

    /** Everybody goes from one end of a line to the other at the same time, on open ground or between two walls. */
    private static int meet(String name, Land land, int[][] ways, int limit) {
        var walkers = new java.util.ArrayList<Walker>();
        var runners = new java.util.ArrayList<Runner>();
        for (var way : ways) {
            walkers.add(new Walker(land, way[0] + 0.5, way[1] + 0.5, (float) Math.toDegrees(Math.atan2(-(way[2] - way[0]), way[3] - way[1]))));
            runners.add(new Runner(way[2] + 0.5, 0, way[3] + 0.5, 1, true));
        }
        for (var walker : walkers) walker.others = walkers.stream().filter(other -> other != walker).toList();
        var there = new boolean[ways.length];
        int last = 0;
        for (int tick = 1; last == 0; tick++) {
            assertTrue(tick < limit, name + " is still under way");
            boolean all = true;
            for (int i = 0; i < ways.length; i++) {
                if (there[i]) continue;
                var walker = walkers.get(i);
                double gx = ways[i][2] + 0.5, gz = ways[i][3] + 0.5;
                if (runners.get(i).course().isEmpty() && Math.hypot(gx - walker.x, gz - walker.z) > 5 && tick % 3 == 0) {
                    var aside = walker.passRight(gx, gz);
                    if (!aside.isEmpty()) runners.get(i).aside(aside);
                }
                var state = walker.step(runners.get(i), gx, 0, gz, true, 3);
                if (TRACE) System.out.printf("%s %d t=%d at=%.2f,%.2f v=%.3f,%.3f yaw=%.0f %s way=%d%s%n", name, i, tick, walker.x, walker.z, walker.vx, walker.vz,
                        walker.yaw, walker.sprinting ? "run" : "walk", runners.get(i).course().size(), runners.get(i).searching() ? " searching" : "");
                assertEquals(Runner.State.GOING, state, name + " " + i + " at " + walker.x + " " + walker.z + " after " + tick);
                there[i] = Math.hypot(gx - walker.x, gz - walker.z) <= 1;
                if (there[i]) walker.dx = walker.dz = 0;
                all &= there[i];
            }
            // Bodies that touch push each other apart, as in vanilla.
            for (var a : walkers) for (var b : a.others) {
                double dx = b.x - a.x, dz = b.z - a.z, far = Math.max(Math.abs(dx), Math.abs(dz));
                if (far >= 0.6 || far < 0.01) continue;
                double by = Math.sqrt(far), push = Math.min(1, 1 / by) * 0.05;
                b.vx += dx / by * push;
                b.vz += dz / by * push;
                a.vx -= dx / by * push;
                a.vz -= dz / by * push;
            }
            if (all) last = tick;
        }
        System.out.printf("MEET %s ticks=%d idle=%d running=%.2f%n", name, last, walkers.stream().mapToInt(w -> w.idle).sum(),
                walkers.stream().mapToInt(w -> w.ran).sum() / (double) walkers.stream().mapToInt(w -> w.ticks).sum());
        return last;
    }

    /** The leaf of an open door leaves 0.8125 blocks for a body of 0.6. Wherever somebody comes from, they get past it. */
    @Test void getsPastTheLeafOfAnOpenDoor() {
        for (boolean low : new boolean[]{true, false}) for (boolean wide : new boolean[]{true, false}) {
            for (int from = -3; from <= 3; from++) for (int off = 0; off < 5; off++) {
                var land = new Land().fill(5, -9, 5, -1, 2).fill(5, 1, 5, 9, 2).door(5, 0, low);
                go("door" + low + from + "," + off, land, 0, from + off * 0.2 - 0.4, 0, 10, -from, 0.5, wide, 70);
                go("back" + low + from + "," + off, land, 10, from + off * 0.2 - 0.4, 0, 0, -from, 0.5, wide, 70);
            }
            // Already against it.
            for (double z : new double[]{0.3, 0.4, 0.47, 0.6, 0.7}) go("against" + low + z, new Land().fill(5, -9, 5, -1, 2).fill(5, 1, 5, 9, 2).door(5, 0, low), 4.2, z - 0.5, 0, 10, 0, 0.5, wide, 50);
        }
    }

    /** Everybody at once, sharing the planning of a tick. Whoever arrives stands there and can still be pushed. */
    private static int crew(String name, Land land, int[][] ways, double radius, int seed, int limit) {
        int count = ways.length;
        var random = new java.util.Random(seed);
        var walkers = new java.util.ArrayList<Walker>();
        for (var way : ways) walkers.add(new Walker(land, way[0] + 0.5, way[1] + 0.5, (way[2] > way[0] ? -90 : 90) + random.nextInt(20) - 10));
        var crew = new Thinking(Integer.getInteger("runner.together", Thinking.TOGETHER), Integer.getInteger("runner.far", Thinking.FAR));
        for (var walker : walkers) {
            walker.others = walkers.stream().filter(other -> other != walker).toList();
            walker.crew = crew;
        }
        var runners = new Runner[count];
        var there = new int[count];
        var spot = new double[count][3];
        int longest = 0, who = 0, again = 0, last = 0, left = count, half = 0, looks = 0, most = 0, first = 0;
        for (int tick = 1; tick < limit && left > 0; tick++) {
            for (int i = 0; i < count; i++) {
                var w = walkers.get(i);
                double gx = ways[i][2] + 0.5, gz = ways[i][3] + 0.5;
                if (there[i] > 0) {
                    w.vx *= 0.546;
                    w.vz *= 0.546;
                    w.x += w.vx;
                    w.z += w.vz;
                    w.dx = w.vx;
                    w.dz = w.vz;
                    continue;
                }
                if (runners[i] == null) runners[i] = new Runner(gx, 0, gz, radius, true);
                if (runners[i].course().isEmpty() && Math.hypot(gx - w.x, gz - w.z) > 5 && tick % 3 == 0) {
                    var aside = w.passRight(gx, gz);
                    if (!aside.isEmpty()) runners[i].aside(aside);
                }
                if (w.step(runners[i], gx, 0, gz, true, 3) != Runner.State.GOING) {
                    runners[i] = null;
                    again++;
                }
                if (Math.hypot(w.x - spot[i][0], w.z - spot[i][1]) > 1) spot[i] = new double[]{w.x, w.z, tick};
                if (tick - spot[i][2] > longest) {
                    longest = tick - (int) spot[i][2];
                    who = i;
                }
                if (TRACE && (tick - spot[i][2] > 40 || left < 4)) System.out.printf("CREW %s %d %d t=%d at=%.3f,%.3f v=%.3f,%.3f way=%d %s%n", name, seed, i, tick, w.x, w.z, w.vx, w.vz, runners[i] == null ? -1 : runners[i].course().size(),
                        runners[i] != null && runners[i].searching() ? "searching" : "");
                if (w.ground && Math.hypot(gx - w.x, gz - w.z) <= radius) {
                    there[i] = last = tick;
                    if (--left == count / 2) half = tick;
                }
            }
            if (tick == 1) first = land.looks;
            else most = Math.max(most, land.looks - looks);
            looks = land.looks;
            for (var a : walkers) for (var b : a.others) {
                double dx = b.x - a.x, dz = b.z - a.z, far = Math.max(Math.abs(dx), Math.abs(dz));
                if (far >= 0.6 || far < 0.01) continue;
                double by = Math.sqrt(far), push = Math.min(1, 1 / by) * 0.05;
                b.vx += dx / by * push;
                b.vz += dz / by * push;
                a.vx -= dx / by * push;
                a.vz -= dz / by * push;
            }
        }
        System.out.printf("CREW_%s seed=%d left=%d half=%d last=%d longest=%d by=%d again=%d looks=%d most=%d first=%d%n", name, seed, left, half, last, longest, who, again, looks / Math.max(1, last), most, first);
        return left;
    }

    private static final int CREWS = Integer.getInteger("runner.crews", 6);

    /**
     * Four on their way past the same empty house with a door in front. They meet in the door. Each time one of them stepped aside it forgot
     * the walls it had seen, and went in again to look for a gap in them.
     */
    @Test void fourGetPastAHouseTogether() {
        int[][] ways = {{20, -5, 3, 18}, {23, -5, 5, 20}, {20, -2, 8, 19}, {12, -4, 12, 18}};
        // The last one was there after 438 and 494 ticks, now after 320 and 322.
        for (int door : new int[]{12, 5}) {
            var land = new Land().fill(0, 0, 25, 13, 6).fill(1, 1, 24, 12, 1).fill(door, 0, door + 1, 0, 1);
            assertEquals(0, crew("HOUSE" + door, land, ways, 1.2, 0, 420));
        }
    }

    /** A crew of 25 through a door one block wide and along a fenced path behind it. */
    @Test void aCrewGoesThroughOneDoor() {
        for (int seed = 0; seed < CREWS; seed++) {
            var land = new Land().fill(12, -9, 12, -1, 2).fill(12, 1, 12, 9, 2).fill(13, -1, 19, -1, 1.5).fill(13, 1, 19, 1, 1.5);
            if (seed % 3 != 2) land.door(12, 0, seed % 3 == 0);
            var ways = new int[25][];
            for (int i = 0; i < 25; i++) ways[i] = new int[]{2 * (i / 5), -4 + 2 * (i % 5), 24 + 2 * (i / 5), -4 + 2 * (i % 5)};
            assertEquals(0, crew("DOOR", land, ways, 0.5, seed, 600));
        }
    }

    /** Twelve from each side on a path two blocks wide between fences. */
    @Test void twoCrewsMeetOnAPath() {
        for (int seed = 0; seed < CREWS; seed++) {
            var land = new Land().fill(5, -1, 21, -1, 1.5).fill(5, 2, 21, 2, 1.5).fill(5, -9, 5, -2, 2).fill(5, 3, 5, 9, 2).fill(21, -9, 21, -2, 2).fill(21, 3, 21, 9, 2);
            var ways = new int[24][];
            for (int i = 0; i < 24; i++) {
                int row = -3 + 2 * (i / 2 % 4), rank = 2 * (i / 8);
                ways[i] = i % 2 == 0 ? new int[]{-rank, row, 26 + rank, row} : new int[]{26 + rank, row, -rank, row};
            }
            assertEquals(0, crew("PATH", land, ways, 1, seed, 900));
        }
    }

    /** Across a field with a few trees, everybody to another place on the other side. */
    @Test void aCrewCrossesAField() {
        for (int seed = 0; seed < CREWS; seed++) {
            var land = new Land();
            for (int x = -2; x <= 34; x++) for (int z = -2; z <= 36; z++)
                if (hash(x + seed * 64, z) % 45 == 0 && Math.floorMod(x, 8) > 1 && Math.floorMod(z, 8) > 3) land.fill(x, z, x, z, 2);
            land.fill(11, 11, 13, 14, 2).fill(19, 20, 22, 22, 2);
            var ways = new int[25][];
            for (int i = 0; i < 25; i++) ways[i] = i % 2 == 0 ? new int[]{0, i, 32, (i * 7) % 25} : new int[]{32, i, 0, (i * 7) % 25};
            assertEquals(0, crew("FIELD", land, ways, 1, seed, 400));
        }
    }

    @Test void peopleWhoMeetPassEachOther() {
        meet("two", new Land(), new int[][]{{0, 0, 20, 0}, {20, 0, 0, 0}}, 200);
        meet("four", new Land(), new int[][]{{-10, 0, 10, 0}, {10, 0, -10, 0}, {0, -10, 0, 10}, {0, 10, 0, -10}}, 200);
        meet("corridor", new Land().fill(0, -2, 20, -2, 2).fill(0, 2, 20, 2, 2), new int[][]{{1, 0, 19, 0}, {19, 0, 1, 0}}, 200);
        meet("gap", new Land().fill(10, -8, 10, -1, 2).fill(10, 1, 10, 8, 2), new int[][]{{0, 0, 20, 0}, {20, 0, 0, 0}, {0, 3, 20, 3}, {20, -3, 0, -3}}, 400);
        for (int seed = 0; seed < Integer.getInteger("runner.crowds", 12); seed++) {
            var random = new java.util.Random(seed);
            var ways = new int[8][];
            for (int i = 0; i < ways.length; i++) {
                double angle = Math.PI * i / 4 + random.nextDouble() * 0.6, far = 9 + random.nextInt(6);
                int x = (int) Math.round(far * Math.cos(angle)), z = (int) Math.round(far * Math.sin(angle));
                ways[i] = new int[]{x, z, -x, -z};
            }
            meet("crowd" + seed, new Land(), ways, 300);
        }
        meet("lane", new Land().fill(0, -1, 20, -1, 2).fill(0, 2, 20, 2, 2), new int[][]{{1, 0, 19, 0}, {19, 0, 1, 0}}, 250);
    }

    /** A path lies a sixteenth below the grass beside it. Feet that stand on both keep the higher level. */
    @Test void runsAlongAStreet() {
        for (boolean wide : new boolean[]{true, false}) {
            var street = new Land();
            for (int x = -3; x <= 47; x++) for (int k = -1; k <= 1; k++) street.fill(x, (int) Math.round(2 * Math.sin(x / 7.0)) + k, x, (int) Math.round(2 * Math.sin(x / 7.0)) + k, -1.0 / 16);
            go("street", street, 0, 1, 0, 44, -1, 1, wide, 250);
            street.fill(9, -3, 10, -3, 1).fill(12, 3, 12, 3, 1).fill(20, -4, 20, -4, 1).fill(38, 2, 38, 2, 1).fill(30, 2, 30, 2, 1.5);
            go("street", street, 0, 1, 0, 44, -1, 1, wide, 250);
            go("street", street, 44, -1, 0, 0, 1, 0.28, wide, 250);
        }
    }

    /** Cells of the shortest way in eight directions, for somebody who knows the map. Negative when there is none. */
    private static double shortest(Land land, Cell from, Cell to) {
        var open = new java.util.PriorityQueue<double[]>(java.util.Comparator.comparingDouble(n -> n[0]));
        var best = new HashMap<Cell, Double>();
        open.add(new double[]{0, from.x(), from.z()});
        best.put(from, 0.0);
        while (!open.isEmpty()) {
            var node = open.remove();
            var at = new Cell((int) node[1], (int) node[2]);
            if (node[0] > best.get(at)) continue;
            if (at.equals(to)) return node[0];
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var next = new Cell(at.x() + dx, at.z() + dz);
                double rise = land.at(next) - land.at(at);
                if (Math.abs(next.x()) > 60 || Math.abs(next.z()) > 60 || land.danger.contains(next) || rise > 1 || rise < -1) continue;
                if (dx != 0 && dz != 0) {
                    var a = new Cell(at.x() + dx, at.z());
                    var b = new Cell(at.x(), at.z() + dz);
                    if (rise != 0 || land.at(a) != land.at(at) || land.at(b) != land.at(at) || land.danger.contains(a) || land.danger.contains(b)) continue;
                }
                double cost = node[0] + Math.hypot(dx, dz);
                if (cost >= best.getOrDefault(next, 1e9)) continue;
                best.put(next, cost);
                open.add(new double[]{cost, next.x(), next.z()});
            }
        }
        return -1;
    }

    /** Hills, trunks, walls and pools at random. Whoever sets out arrives, unhurt and without long ways round. */
    @Test void crossesCountryItHasNeverSeen() {
        double ticks = 0, way = 0, least = 0, ran = 0, idle = 0, slow = 0, hop = 0, hang = 0;
        int lands = Integer.getInteger("runner.lands", 40);
        for (int seed = Integer.getInteger("runner.seed", 0); seed < lands; seed++) {
            var random = new java.util.Random(seed);
            var land = new Land();
            int kind = seed % 4;
            for (int x = -6; x <= 36; x++) for (int z = -14; z <= 14; z++) {
                boolean end = x < 2 || x > 28;
                if (end) continue;
                double hill = Math.floor(2.4 + 1.2 * Math.sin((x + seed) / 3.1) + 1.2 * Math.cos((z - seed) / 3.7 + x / 9.0));
                if (kind == 1 || kind == 3) land.fill(x, z, x, z, Math.min(hill, Math.min(x - 1, 29 - x)));
                if (kind != 1 && random.nextInt(9) == 0) land.fill(x, z, x, z, land.at(new Cell(x, z)) + 2);
                if (kind == 2 && random.nextInt(14) == 0) land.lava(x, z, x, z);
            }
            if (kind == 0) for (int k = 0; k < 5; k++) {
                int x = 4 + random.nextInt(20), z = random.nextInt(16) - 8, long_ = 3 + random.nextInt(7);
                if (random.nextBoolean()) land.fill(x, z, x, z + long_, 2); else land.fill(x, z, x + long_, z, 2);
            }
            var from = new Cell(0, random.nextInt(9) - 4);
            var to = new Cell(30, random.nextInt(9) - 4);
            double known = shortest(land, from, to);
            if (known < 0) continue;
            if (TRACE) for (int z = -14; z <= 14; z++) {
                var row = new StringBuilder("MAP" + seed + " ");
                for (int x = -6; x <= 36; x++) {
                    var cell = new Cell(x, z);
                    row.append(cell.equals(from) ? 'S' : cell.equals(to) ? 'G' : land.danger.contains(cell) ? '~' : (char) ('0' + (int) land.at(cell)));
                }
                System.out.println(row + " " + z);
            }
            var walker = go("land" + seed, land, from.x(), from.z(), random.nextInt(360), to.x(), to.z(), seed % 3 == 0 ? 0.28 : 1, true, 900);
            ticks += walker.ticks;
            way += walker.travelled;
            least += known;
            ran += walker.ran;
            idle += walker.idle;
            slow += walker.slow;
            hop += walker.hop;
            hang += walker.hang;
        }
        System.out.printf("LANDS ticks=%.0f way=%.2f running=%.2f idle=%.3f speed=%.3f slow=%.0f hop=%.0f hang=%.0f%n", ticks, way / least, ran / ticks, idle / ticks, least / ticks,
                slow, hop, hang);
    }

    /** The hills of the walking bench, seen from above. # is a trunk or a boulder, w a pond. */
    private static final String HILLS = """
            .......11244433211..........#112222221333333321#.......
            .......11344443211.....#.....112222223333333321........
            ........1244443211..........1112222223333333321........
            ........1234433221......1111112#222243333333321........
            ........12333#32211..#1111111222555443333#3332.........
            ........123333322111111111#11115555543322233321........
            ........11233322211111111wwwww11565543322223331........
            .........122222221111111wwwwwww1166543322223#31........
            .........122222221111211wwwwwww#16654332#223311........
            .........122222221111111wwwwwww1165543322223311........
            .......#.1222222111#11211wwwww11555543322#33111........
            .........11122111111#11211111#14#44443333333111........
            .........11111111111111111111144444333333#3111.........
            ..........1#1111111111111111113333333333331111.........
            ................1111111111111.2#2223333111111..........
            .................11111111.....222222333121111..........
            ................111111111.#...222222333121111..........
            ..........1....11111111#1.....13333333#44411#..........
            .........11...11112221111....11111111344443111.........
            ........1111.111222222111....1112222224#443311.........
            ........111111112233322#1....1122222224#444331.........
            ........11111112233333211....12233332244444332.........
            ........11111112233333211....122333322444444321........
            ........11111112233333211....122333322444443321........
            ........1#111#12223332211...1112222222443333321........
            .......#112111222222222111111111222221333333#21........
            ........112222222222211111111111#11111133333321#.......
            ........112222221111111111111111...#11111111#1.........
            ........11223222111111111222111........1111111.#.......
            ........11233322111..111222211#.....#...11#111.........
            ........112232221#1111112222111...#...11111111.........
            """;

    private static Land hills() {
        var land = new Land();
        var rows = HILLS.lines().toList();
        for (int z = 0; z < rows.size(); z++) for (int x = 0; x < rows.get(z).length(); x++) switch (rows.get(z).charAt(x)) {
            case '#' -> land.fill(x, z, x, z, 9);
            case 'w' -> land.lava(x, z, x, z);
            case '.' -> {}
            default -> land.fill(x, z, x, z, rows.get(z).charAt(x) - '0');
        }
        return land;
    }

    @Test void findsTheWayUpABankItStandsBefore() {
        for (int[] way : new int[][]{{49, 21, 5, 21}, {5, 9, 49, 9}, {5, 21, 49, 21}, {49, 9, 5, 9}}) {
            var land = hills();
            var walker = go("hills" + way[0] + "," + way[1], land, way[0], way[1], 0, way[2], way[3], 1, true, 900);
            double least = shortest(land, new Cell(way[0], way[1]), new Cell(way[2], way[3]));
            System.out.printf("HILLS %s way=%.2f of %.1f speed=%.3f%n", java.util.Arrays.toString(way), walker.travelled / least, least, least / walker.ticks);
        }
    }

    /** Short errands over the hills without looking for ways round, as for a log or a block. Whoever cannot get there soon says so. */
    @Test void neverHopsOnOneSpot() {
        var random = new java.util.Random(5);
        int arrived = 0, ended = 0, longest = 0, ticks = 0, lost = 0;
        for (int errand = 0; errand < Integer.getInteger("runner.errands", 300); errand++) {
            var land = hills();
            int x = 6 + random.nextInt(42), z = 1 + random.nextInt(29);
            double turn = random.nextDouble() * 2 * Math.PI, far = 4 + random.nextInt(9);
            int gx = Math.clamp((int) Math.round(x + far * Math.cos(turn)), 5, 48), gz = Math.clamp((int) Math.round(z + far * Math.sin(turn)), 0, 30);
            var from = new Cell(x, z);
            var to = new Cell(gx, gz);
            if (land.danger.contains(from) || land.danger.contains(to) || land.at(from) > 8 || land.at(to) > 8) continue;
            var walker = new Walker(land, x + 0.5, z + 0.5, random.nextInt(360));
            var runner = new Runner(gx + 0.5, land.at(to), gz + 0.5, 1.65, false);
            var state = Runner.State.GOING;
            double spotX = walker.x, spotZ = walker.z;
            int since = 0, stay = 0;
            while (state == Runner.State.GOING && walker.ticks < 600
                    && !(Math.hypot(gx + 0.5 - walker.x, gz + 0.5 - walker.z) <= 1.65 && walker.ground && Math.abs(walker.y - land.at(to)) <= 1.25)) {
                state = walker.step(runner, gx + 0.5, land.at(to), gz + 0.5, true, 3);
                if (Math.hypot(walker.x - spotX, walker.z - spotZ) > 2.5) {
                    spotX = walker.x;
                    spotZ = walker.z;
                    since = walker.ticks;
                }
                stay = Math.max(stay, walker.ticks - since);
                if (TRACE) System.out.printf("errand%d t=%d at=%.2f,%.2f,%.2f v=%.3f,%.3f yaw=%.0f %s%s way=%d%n", errand, walker.ticks, walker.x, walker.y, walker.z, walker.vx, walker.vz,
                        walker.yaw, walker.sprinting ? "run" : "walk", walker.ground ? "" : " air", runner.course().size());
            }
            if (stay > 40) System.out.printf("ERRAND %d from %s to %s@%.0f %s after %d stay=%d jumps=%d at %.2f %.2f %.2f%n", errand, from, to, land.at(to), state, walker.ticks, stay, walker.jumps, walker.x, walker.y, walker.z);
            if (state == Runner.State.GOING) arrived++;
            else {
                ended++;
                lost += walker.ticks;
            }
            ticks += walker.ticks;
            longest = Math.max(longest, stay);
        }
        System.out.printf("ERRANDS arrived=%d ended=%d ticks=%d lost=%d longest=%d%n", arrived, ended, ticks, lost, longest);
        // The limit, and what a jump that has begun takes to come down.
        assertTrue(longest <= 80 + Stride.AIRTIME + 2, "stayed on one spot for " + longest);
    }

    /** A log on a ledge two blocks up, and a goal that is always one block above the feet, as {@link Gather} sets it while it climbs. */
    @Test void saysSoWhenAGoalRisesWithEveryHop() {
        // One block to hop on before the ledge, and nothing that leads on from it.
        var land = new Land().fill(12, -12, 30, 12, 3).fill(11, 0, 11, 0, 1);
        var walker = new Walker(land, 2.5, 0.5, -90);
        var runner = new Runner(15.5, 1, 0.5, 1.65, false);
        var state = Runner.State.GOING;
        while (state == Runner.State.GOING && walker.ticks < 400) {
            double rise = walker.ground ? Math.min(walker.y + 1, 3) : 3;
            runner.aim(15.5, rise, 0.5);
            state = walker.step(runner, 15.5, rise, 0.5, true, 3);
        }
        System.out.printf("LEDGE %s after %d jumps=%d%n", state, walker.ticks, walker.jumps);
        assertEquals(Runner.State.NO_WAY, state);
        assertTrue(walker.ticks < 160, "after " + walker.ticks);
    }

    /** A hollow two blocks deep that a crew has dug out, and a goal on the ground behind one end of it. */
    private static Land hollow(int length, int width) { return new Land().fill(-60, -60, 60, 60, 2).fill(0, 0, length - 1, width - 1, 0); }

    /** Somebody goes round once, has seen every wall and says so. Before, it ran from one end to the other for 2,400 ticks. */
    @Test void saysThatItIsShutInAfterOneRound() {
        for (int[] size : new int[][]{{23, 4, 150}, {16, 16, 150}, {9, 9, 40}, {40, 4, 600}}) for (int from : new int[]{1, size[0] / 2, size[0] - 2}) for (int turned = 0; turned < 360; turned += 90) {
            double gx = size[0] + 3.5, gz = size[1] / 2 + 0.5;
            var walker = new Walker(hollow(size[0], size[1]), from + 0.5, gz, turned);
            var runner = new Runner(gx, 2, gz, 1, true);
            var state = Runner.State.GOING;
            while (state == Runner.State.GOING && walker.ticks < size[2]) state = walker.step(runner, gx, 2, gz, true, 3);
            String where = size[0] + "x" + size[1] + " from " + from + " turned " + turned + " after " + walker.ticks;
            assertEquals(Runner.State.NO_WAY, state, where);
            assertTrue(runner.shutIn(), where);
        }
    }

    /** One step in the far corner, away from the goal, is a way out, and then nobody is shut in. */
    @Test void findsTheOneStepOutOfAHollow() {
        for (int corner = 0; corner < 4; corner++) for (int from : new int[]{1, 11, 21}) {
            int x = corner % 2 == 0 ? 0 : 22, z = corner < 2 ? 0 : 3;
            go("hollow", hollow(23, 4).fill(x, z, x, z, 1), from, 2, 0, 26, 2, 1, true, 500);
        }
    }

    /** Somebody who works on the only step is no wall. */
    @Test void isNotShutInByAPerson() {
        var land = hollow(23, 4).fill(22, 0, 22, 0, 1);
        var walker = new Walker(land, 3.5, 2.5, -90);
        walker.others = List.of(new Walker(land, 22.5, 0.5, 0));
        var runner = new Runner(26.5, 2, 2.5, 1, true);
        for (var state = Runner.State.GOING; state == Runner.State.GOING && walker.ticks < 600; ) state = walker.step(runner, 26.5, 2, 2.5, true, 3);
        assertTrue(!runner.shutIn(), "after " + walker.ticks);
    }
}
