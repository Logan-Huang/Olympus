package dev.olympus.server;

import dev.olympus.server.TechBuild.Anchor;
import dev.olympus.server.TechBuild.CaneFarm;
import dev.olympus.server.TechBuild.CobbleGenerator;
import dev.olympus.server.TechBuild.CreeperFarm;
import dev.olympus.server.TechBuild.Facing;
import dev.olympus.server.TechBuild.Mob;
import dev.olympus.server.TechBuild.SpawnerFarm;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;

final class TechDesignsTest {
    private record P(int x, int y, int z) {
        P add(int dx, int dy, int dz) { return new P(x + dx, y + dy, z + dz); }
    }

    private static Map<P, String> cells(TechPlan plan) {
        var map = new HashMap<P, String>();
        for (var c : plan.cells()) assertNull(map.put(new P(c.x(), c.y(), c.z()), c.state()), "duplicate cell");
        return map;
    }

    private static P mark(TechPlan plan, String kind) {
        var m = plan.mark(kind);
        assertNotNull(m, kind);
        return new P(m.x(), m.y(), m.z());
    }

    private static boolean solid(String state) {
        return state != null && (state.equals(TechDesigns.SOLID) || state.equals(TechDesigns.GLASS));
    }

    private static boolean ceiling(String state) {
        return state != null && state.startsWith("minecraft:oak_trapdoor[") && "top".equals(TechPlan.property(state, "half"))
                && "false".equals(TechPlan.property(state, "open"));
    }

    private static boolean gate(String state) {
        return state != null && state.startsWith("minecraft:oak_fence_gate[") && "true".equals(TechPlan.property(state, "open"));
    }

    private static int[] step(String facing) {
        return switch (facing) {
            case "north" -> new int[]{0, -1};
            case "south" -> new int[]{0, 1};
            case "east" -> new int[]{1, 0};
            case "west" -> new int[]{-1, 0};
            default -> new int[]{0, 0};
        };
    }

    @Test void parsesOnlyCanonicalCodes() {
        for (var code : List.of("creeper_farm/7/2/24/south", "creeper_farm/3/1/23/north", "spawner_xp/skeleton/east/11/latest",
                "spawner_xp/zombie/west/6/-120,-31,4410", "cane_farm/7/north", "cobble_generator/west")) {
            assertEquals(code, TechBuild.parse(code).code());
            assertTrue(TechBuild.valid(code));
        }
        for (var code : List.of("", "creeper_farm/8/1/24/south", "creeper_farm/7/0/24/south", "creeper_farm/7/1/22/south",
                "creeper_farm/7/1/41/south", "creeper_farm/07/1/24/south", "creeper_farm/7/1/24/up", "spawner_xp/spider/east/12/latest",
                "spawner_xp/skeleton/east/12/latest", "spawner_xp/skeleton/east/5/latest", "spawner_xp/zombie/east/9/-0,1,2",
                "spawner_xp/zombie/east/9/1,400,2", "spawner_xp/zombie/east/9/1,2", "cane_farm/8/north", "cane_farm/2/north",
                "cobble_generator/south ", "cobble_generator/south\n", "COBBLE_GENERATOR/south", "cobble_generator/south/extra",
                "spawner_xp/zombie/east/9/30000000,0,0", "creeper_farm/7/2/24/south;stop")) {
            assertFalse(TechBuild.valid(code), code);
        }
        assertFalse(TechBuild.valid(null));
        assertFalse(TechBuild.valid("a".repeat(81)));
    }

    @Test void clampsPlannerParameters() {
        assertEquals("creeper_farm/7/3/40/south", CreeperFarm.clamped(99, 9, 999, null).code());
        assertEquals("creeper_farm/3/1/23/east", CreeperFarm.clamped(-4, 0, 1, Facing.EAST).code());
        assertEquals("spawner_xp/zombie/south/11/latest", SpawnerFarm.clamped(Mob.ZOMBIE, null, 40, null).code());
        assertEquals("spawner_xp/skeleton/north/6/1,2,3", SpawnerFarm.clamped(Mob.SKELETON, Facing.NORTH, 0, new Anchor(1, 2, 3)).code());
        assertEquals("cane_farm/7/south", CaneFarm.clamped(64, null).code());
        assertEquals("cane_farm/3/west", CaneFarm.clamped(1, Facing.WEST).code());
        assertThrows(IllegalArgumentException.class, () -> new Anchor(0, 320, 0));
        assertThrows(IllegalArgumentException.class, () -> new CreeperFarm(7, 1, 22, Facing.SOUTH));
    }

    @Test void everyPlanIsBoundedAndCountsItsMaterials() {
        var builds = new java.util.ArrayList<TechBuild>();
        for (var f : Facing.values()) {
            builds.add(new CreeperFarm(7, 3, 40, f));
            builds.add(new CreeperFarm(3, 1, 23, f));
            builds.add(new SpawnerFarm(Mob.SKELETON, f, 11, null));
            builds.add(new SpawnerFarm(Mob.ZOMBIE, f, 6, null));
            builds.add(new CaneFarm(7, f));
            builds.add(new CaneFarm(3, f));
            builds.add(new CobbleGenerator(f));
        }
        for (var build : builds) {
            var plan = TechDesigns.plan(build);
            assertEquals(build.code(), plan.code());
            var bill = new HashMap<String, Integer>();
            for (var c : plan.cells()) {
                assertTrue(c.x() >= 0 && c.x() < plan.width() && c.y() >= 0 && c.y() < plan.height()
                        && c.z() >= 0 && c.z() < plan.depth(), "inside bounds " + c);
                assertTrue(c.state().startsWith("minecraft:"), c.state());
                var item = TechPlan.item(c.state());
                if (item != null) bill.merge(item, 1, Integer::sum);
            }
            assertEquals(bill, plan.materials(), build.code());
            assertEquals(plan.cells().size(), cells(plan).size());
            for (var m : plan.marks()) assertTrue(m.x() >= 0 && m.x() < plan.width() && m.y() >= 0 && m.y() < plan.height()
                    && m.z() >= 0 && m.z() < plan.depth(), "mark inside bounds " + m);
            assertFalse(plan.notes().isEmpty());
            assertTrue(plan.width() <= 64 && plan.depth() <= 64 && plan.height() <= 64);
        }
    }

    @Test void creeperFarmIsDarkCreeperOnlyAndDrainsToTheHopper() {
        for (var f : Facing.values()) for (int arm = 3; arm <= 7; arm += 2) for (int layers = 1; layers <= 3; layers++) {
            var build = new CreeperFarm(arm, layers, 24, f);
            var plan = TechDesigns.creeper(build);
            var grid = cells(plan);
            var roles = new HashMap<P, String>();
            for (var c : plan.cells()) roles.put(new P(c.x(), c.y(), c.z()), c.role());
            var hopper = mark(plan, "collect");
            var chest = mark(plan, "chest");
            var hopperState = grid.get(hopper);
            assertTrue(hopperState.startsWith("minecraft:hopper["), hopperState);
            var out = step(TechPlan.property(hopperState, "facing"));
            assertEquals(chest, hopper.add(out[0], 0, out[1]), "hopper feeds the chest");
            assertTrue(grid.get(chest).startsWith("minecraft:chest["));
            // The chest opens: no conductor above it.
            assertEquals(TechDesigns.GLASS, grid.get(chest.add(0, 1, 0)));
            var stand = mark(plan, "stand");
            assertEquals(TechDesigns.AIR, grid.get(stand));
            assertEquals(TechDesigns.AIR, grid.get(stand.add(0, 1, 0)));
            int floors = 0, wet = 0;
            int platform = mark(plan, "platform").y();
            for (var e : grid.entrySet()) {
                var p = e.getKey();
                var s = e.getValue();
                if (TechPlan.source(s)) wet++;
                if (s.contains("torch")) assertTrue(p.y() < platform - 20, "no light near the platform");
                if (!s.equals(TechDesigns.SOLID) || !"spawn floor".equals(roles.get(p))) continue;
                floors++;
                // Feet clear, the head cell holds a top trapdoor: 1.8125 blocks of clearance.
                assertEquals(TechDesigns.AIR, grid.get(p.add(0, 1, 0)));
                assertTrue(ceiling(grid.get(p.add(0, 2, 0))), "top trapdoor over " + p);
                // A 1.4-wide spider box reaches 0.2 into every neighbouring column. One of them is a wall.
                boolean blocked = false;
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    blocked |= (dx != 0 || dz != 0) && TechDesigns.SOLID.equals(grid.get(p.add(dx, 1, dz)));
                assertTrue(blocked, "spider-proof lane at " + p);
                // An open trapdoor drop is beside every lane, except the corner cells that touch two.
                boolean drop = false;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                    drop |= String.valueOf(grid.get(p.add(d[0], 0, d[1]))).contains("open=true");
                assertTrue(drop, "trapdoor beside " + p);
            }
            assertEquals(layers * (8 * arm - 4), floors);
            assertEquals(layers * 4, wet, "one source at the end of each arm");
            // Every open, wet or trapdoor cell in the platform is enclosed by planned cells.
            for (var e : grid.entrySet()) {
                var p = e.getKey();
                if (p.y() < platform - 2) continue;
                var s = e.getValue();
                boolean open = s.equals(TechDesigns.AIR) || s.startsWith("minecraft:water") || s.contains("trapdoor")
                        || s.contains("fence_gate");
                if (!open) continue;
                for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}})
                    assertNotNull(grid.get(p.add(d[0], d[1], d[2])), "sealed platform at " + p);
            }
            // The roof is bottom slabs, so nothing spawns on top, and every column below is covered.
            int roof = platform + 5 * (layers - 1) + 3;
            for (var e : grid.entrySet()) if (e.getKey().y() == roof) assertEquals(TechDesigns.ROOF, e.getValue());
            // Water levels fall toward an open fence gate over a straight, dry chute to the hopper.
            for (int k = 0; k < layers; k++) {
                int y = platform + 5 * k - 1;
                var gate = new P(hopper.x(), y, hopper.z());
                assertTrue(gate(grid.get(gate)), "open gate at " + gate);
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int previous = -1;
                    for (int i = 1; i <= arm; i++) {
                        var s = grid.get(gate.add(d[0] * i, 0, d[1] * i));
                        int level = Integer.parseInt(TechPlan.property(s, "level"));
                        assertEquals(i == arm ? 0 : arm - i, level);
                        assertTrue(previous < 0 || level < previous);
                        previous = level;
                    }
                }
            }
            int fall = platform - 1 - (hopper.y() + 1);
            assertTrue(fall >= 23, "a 20-health creeper dies from " + fall + " blocks");
            for (int y = hopper.y() + 1; y <= platform - 2; y++)
                assertEquals(TechDesigns.AIR, grid.get(new P(hopper.x(), y, hopper.z())), "dry chute");
        }
    }

    @Test void spawnerFarmSweepsTheRoomIntoAShaftWithinActivationRange() {
        for (var f : Facing.values()) for (int fall = 6; fall <= 11; fall++) {
            var plan = TechDesigns.spawner(new SpawnerFarm(Mob.SKELETON, f, fall, null));
            var grid = cells(plan);
            var spawner = mark(plan, "spawner");
            assertNull(grid.get(spawner), "the existing spawner is left alone");
            var stand = mark(plan, "stand");
            double dx = stand.x() + 0.5 - (spawner.x() + 0.5), dz = stand.z() + 0.5 - (spawner.z() + 0.5);
            double dy = spawner.y() + 0.5 - stand.y();
            assertTrue(Math.sqrt(dx * dx + dy * dy + dz * dz) < 15.75, "stand activates the spawner");
            // The 9 by 9 spawn volume is clear, dark and swept by water with sources on one side only.
            int sources = 0;
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                for (int y = 0; y <= 2; y++) {
                    var p = spawner.add(x, y, z);
                    if (!p.equals(spawner)) assertEquals(TechDesigns.AIR, grid.get(p));
                }
                assertTrue(solid(grid.get(spawner.add(x, 3, z))), "ceiling");
                var water = grid.get(spawner.add(x, -1, z));
                if (TechPlan.source(water)) sources++;
                assertTrue(water.startsWith("minecraft:water") || water.startsWith("minecraft:oak_wall_sign"));
            }
            assertEquals(9, sources);
            for (var e : grid.entrySet()) {
                assertFalse(e.getValue().contains("torch") || e.getValue().contains("lantern"), "no light");
                if (TechPlan.source(e.getValue()) && e.getKey().y() == spawner.y() - 1) {
                    // No cell beside two sources, so the room never turns into still water.
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        var n = e.getKey().add(d[0], 0, d[1]);
                        if (!String.valueOf(grid.get(n)).startsWith("minecraft:water[") || TechPlan.source(grid.get(n))) continue;
                        int count = 0;
                        for (int[] g : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                            if (TechPlan.source(String.valueOf(grid.get(n.add(g[0], 0, g[1]))))) count++;
                        assertTrue(count < 2, "infinite source at " + n);
                    }
                }
            }
            // Mobs land on a slab over a hopper that feeds the chest. The window is a half-block gap
            // between two slabs, level with the mobs' feet and the player's eyes.
            var kill = mark(plan, "kill");
            assertEquals(TechDesigns.ROOF, grid.get(kill.add(0, -1, 0)), "kill floor");
            var hopper = kill.add(0, -2, 0);
            var h = grid.get(hopper);
            assertTrue(h.startsWith("minecraft:hopper["));
            var out = step(TechPlan.property(h, "facing"));
            var chest = hopper.add(out[0], 0, out[1]);
            assertEquals(mark(plan, "chest"), chest);
            var sill = chest.add(0, 1, 0);
            assertEquals(TechDesigns.ROOF, grid.get(sill), "chest still opens under a slab");
            assertEquals(TechDesigns.ROOF, grid.get(sill.add(0, 1, 0)), "window head");
            assertTrue(solid(grid.get(sill.add(0, 2, 0))), "hidden from skeletons");
            assertEquals(stand, chest.add(out[0], 0, out[1]));
            assertEquals(TechDesigns.AIR, grid.get(stand));
            assertEquals(TechDesigns.AIR, grid.get(stand.add(0, 1, 0)));
            assertTrue(solid(grid.get(stand.add(0, 2, 0))), "stand ceiling");
            double eye = stand.y() + 1.62, gapLow = kill.y() - 0.5, gapHigh = kill.y();
            assertTrue(eye > gapLow && eye < gapHigh, "eyes in the window gap");
            assertEquals(0.5, gapHigh - gapLow, 1e-9, "orbs pass, a 0.975-tall baby zombie does not");
            for (int y = kill.y(); y <= spawner.y() - 3; y++) assertEquals(TechDesigns.AIR, grid.get(new P(kill.x(), y, kill.z())));
            assertEquals(fall, spawner.y() - 2 - kill.y());
            // The shaft and kill cell are walled on every side but the window.
            for (int y = kill.y() - 2; y <= spawner.y() - 4; y++) for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                var n = new P(kill.x() + d[0], y, kill.z() + d[1]);
                if (n.x() == sill.x() && n.z() == sill.z() && y >= chest.y() && y <= sill.y() + 1) continue;
                assertTrue(solid(grid.get(n)), "shaft wall at " + n);
            }
            // Wall signs stop both water layers above the shaft and every sign has its wall.
            for (var e : grid.entrySet()) {
                if (!e.getValue().startsWith("minecraft:oak_wall_sign")) continue;
                var back = step(TechPlan.turn(TechPlan.property(e.getValue(), "facing"), 2));
                assertTrue(solid(grid.get(e.getKey().add(back[0], 0, back[1]))), "sign support");
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new SpawnerFarm(Mob.SKELETON, Facing.SOUTH, 12, null));
        assertTrue(TechDesigns.activation(11) < 15.75 && TechDesigns.activation(12) > 16);
    }

    @Test void caneFarmWiresOneObserverToEveryPiston() {
        for (var f : Facing.values()) for (int n = 3; n <= 7; n++) {
            var plan = TechDesigns.cane(new CaneFarm(n, f));
            var grid = cells(plan);
            int pistons = 0, wires = 0, canes = 0;
            for (var e : grid.entrySet()) {
                var s = e.getValue();
                var p = e.getKey();
                if (s.startsWith("minecraft:piston[")) {
                    pistons++;
                    var d = step(TechPlan.property(s, "facing"));
                    var target = p.add(d[0], 0, d[1]);
                    assertEquals(TechDesigns.AIR, grid.get(target), "piston pushes into the second cane block");
                    assertEquals(TechDesigns.CANE, grid.get(target.add(0, -1, 0)));
                    assertEquals(TechDesigns.SOLID, grid.get(p.add(0, 1, 0)), "powered block over the piston");
                    assertEquals(TechDesigns.WIRE, grid.get(p.add(0, 2, 0)));
                }
                if (s.equals(TechDesigns.WIRE)) {
                    wires++;
                    assertTrue(solid(grid.get(p.add(0, -1, 0))), "wire support");
                }
                if (s.equals(TechDesigns.CANE)) {
                    canes++;
                    assertEquals(TechDesigns.MUD, grid.get(p.add(0, -1, 0)));
                    assertTrue(grid.get(p.add(0, -2, 0)).startsWith("minecraft:hopper["));
                    boolean water = false;
                    for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                        water |= String.valueOf(grid.get(p.add(d[0], -1, d[1]))).startsWith("minecraft:water");
                    assertTrue(water, "cane soil beside water");
                }
                if (s.startsWith("minecraft:water")) {
                    int level = Integer.parseInt(TechPlan.property(s, "level"));
                    assertTrue(level >= 0 && level <= 7);
                }
            }
            assertEquals(n, pistons);
            assertEquals(n, canes);
            assertEquals(n + 3, wires);
            assertEquals(1, plan.materials().get("observer"));
            assertEquals(n + 2, plan.materials().get("hopper"));
            assertEquals(1, plan.materials().get("water_bucket"));
            // Every hopper reaches the chest.
            var chest = mark(plan, "chest");
            for (var e : grid.entrySet()) {
                if (!e.getValue().startsWith("minecraft:hopper[")) continue;
                var p = e.getKey();
                for (int i = 0; i < 16 && !p.equals(chest); i++) {
                    var facing = TechPlan.property(grid.get(p), "facing");
                    var d = step(facing);
                    p = p.add(d[0], facing.equals("down") ? -1 : 0, d[1]);
                }
                assertEquals(chest, p);
            }
            var observer = mark(plan, "observer");
            var o = grid.get(observer);
            var d = step(TechPlan.property(o, "facing"));
            var watched = observer.add(d[0], 0, d[1]);
            assertEquals(TechDesigns.AIR, grid.get(watched), "watches the third block, outside the piston's reach");
            assertEquals(TechDesigns.CANE, grid.get(watched.add(0, -2, 0)));
            assertEquals(TechDesigns.WIRE, grid.get(observer.add(-d[0], 0, -d[1])), "observer output into dust");
        }
    }

    @Test void cobbleGeneratorKeepsWaterOutOfTheGeneratorCell() {
        for (var f : Facing.values()) {
            var plan = TechDesigns.cobble(new CobbleGenerator(f));
            var grid = cells(plan);
            var gen = mark(plan, "generator");
            assertEquals(TechDesigns.AIR, grid.get(gen));
            assertEquals(TechDesigns.AIR, grid.get(gen.add(0, 1, 0)), "a drop shoved out of the refilled cell rises");
            int lava = 0, water = 0;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                var s = String.valueOf(grid.get(gen.add(d[0], 0, d[1])));
                if (s.equals(TechDesigns.lava(0))) {
                    lava++;
                    var source = gen.add(d[0], 0, d[1]);
                    for (int[] g : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                        var n = source.add(g[0], 0, g[1]);
                        if (!n.equals(gen)) assertEquals(TechDesigns.SOLID, grid.get(n), "lava contained");
                    }
                }
                if (s.startsWith("minecraft:water")) {
                    water++;
                    // The flowing water sits over a hole it falls into, so it never spreads sideways.
                    var below = gen.add(d[0], -1, d[1]);
                    assertEquals(TechDesigns.water(8), grid.get(below));
                }
            }
            assertEquals(1, lava);
            assertEquals(1, water);
            var stand = mark(plan, "stand");
            assertEquals(TechDesigns.AIR, grid.get(stand));
            assertEquals(2, Math.abs(stand.x() - gen.x()) + Math.abs(stand.z() - gen.z()));
            var between = new P((stand.x() + gen.x()) / 2, gen.y(), (stand.z() + gen.z()) / 2);
            assertEquals(TechDesigns.AIR, grid.get(between), "the stand sees the generator cell");
            // Every drop lands on the hopper floor and goes straight into the chest under the gap.
            var collect = gen.add(0, -1, 0);
            var chest = mark(plan, "chest");
            assertEquals(collect, mark(plan, "collect"));
            assertTrue(String.valueOf(grid.get(collect)).startsWith("minecraft:hopper["));
            assertEquals(between.add(0, -1, 0), chest);
            var facing = TechPlan.property(grid.get(collect), "facing");
            int[] step = switch (facing) { case "north" -> new int[]{0, -1}; case "south" -> new int[]{0, 1};
                case "east" -> new int[]{1, 0}; default -> new int[]{-1, 0}; };
            assertEquals(chest, collect.add(step[0], 0, step[1]), "hopper points into the chest");
            assertTrue(String.valueOf(grid.get(chest)).startsWith("minecraft:chest["));
            assertEquals(1, plan.materials().get("lava_bucket"));
            assertEquals(1, plan.materials().get("water_bucket"));
        }
    }

    @Test void turningRotatesFacingAndAxis() {
        assertEquals("minecraft:hopper[enabled=true,facing=west]", TechPlan.rotateState("minecraft:hopper[enabled=true,facing=south]", 1));
        assertEquals("minecraft:hopper[enabled=true,facing=down]", TechPlan.rotateState("minecraft:hopper[enabled=true,facing=down]", 3));
        assertEquals("minecraft:oak_log[axis=z]", TechPlan.rotateState("minecraft:oak_log[axis=x]", 1));
        assertEquals("minecraft:oak_log[axis=x]", TechPlan.rotateState("minecraft:oak_log[axis=x]", 2));
        assertArrayEquals(new int[]{-1, 0}, TechPlan.rotate(0, 1, 1));
        // A south-facing collection turned to face east puts the chest east of the hopper.
        var plan = TechDesigns.creeper(new CreeperFarm(3, 1, 23, Facing.EAST));
        var hopper = plan.mark("collect");
        var chest = plan.mark("chest");
        assertEquals(1, chest.x() - hopper.x());
        assertEquals(0, chest.z() - hopper.z());
    }

    @Test void writesASpongeVersionThreeSchematic() throws IOException {
        for (var build : List.<TechBuild>of(new CreeperFarm(7, 2, 24, Facing.SOUTH), new SpawnerFarm(Mob.ZOMBIE, Facing.WEST, 11,
                new Anchor(-29_999_984, -64, -29_999_984)), new CaneFarm(5, Facing.NORTH), new CobbleGenerator(Facing.EAST))) {
            var plan = TechDesigns.plan(build);
            var name = TechSchematic.fileName(plan);
            assertTrue(name.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}\\.schem"), name);
            var bytes = TechSchematic.write(plan);
            assertTrue(bytes.length < 128 * 1024);
            var root = read(bytes);
            @SuppressWarnings("unchecked") var schematic = (Map<String, Object>) root.get("Schematic");
            assertEquals(3, schematic.get("Version"));
            assertEquals(TechSchematic.DATA_VERSION, schematic.get("DataVersion"));
            int w = (short) schematic.get("Width"), h = (short) schematic.get("Height"), l = (short) schematic.get("Length");
            assertEquals(plan.width(), w);
            assertEquals(plan.height(), h);
            assertEquals(plan.depth(), l);
            @SuppressWarnings("unchecked") var blocks = (Map<String, Object>) schematic.get("Blocks");
            @SuppressWarnings("unchecked") var palette = (Map<String, Object>) blocks.get("Palette");
            var byIndex = new HashMap<Integer, String>();
            for (var e : palette.entrySet()) assertNull(byIndex.put((Integer) e.getValue(), e.getKey()));
            assertEquals(TechSchematic.VOID, byIndex.get(0));
            var data = (byte[]) blocks.get("Data");
            var decoded = new String[w * h * l];
            int offset = 0;
            for (int i = 0; i < decoded.length; i++) {
                int value = 0, shift = 0, b;
                do {
                    b = data[offset++] & 0xff;
                    value |= (b & 0x7f) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0);
                decoded[i] = byIndex.get(value);
            }
            assertEquals(data.length, offset);
            var planned = new HashSet<Integer>();
            for (var c : plan.cells()) {
                int index = (c.y() * l + c.z()) * w + c.x();
                planned.add(index);
                assertEquals(TechPlan.flowing(c.state()) ? "minecraft:air" : c.state(), decoded[index]);
            }
            for (int i = 0; i < decoded.length; i++) if (!planned.contains(i)) assertEquals(TechSchematic.VOID, decoded[i]);
        }
    }

    // A minimal reader for the tags the writer emits.
    private static Map<String, Object> read(byte[] gz) throws IOException {
        try (var in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(gz)))) {
            assertEquals(10, in.readByte());
            assertEquals("", in.readUTF());
            var root = compound(in);
            assertEquals(-1, in.read());
            return root;
        }
    }

    private static Map<String, Object> compound(DataInputStream in) throws IOException {
        var map = new java.util.LinkedHashMap<String, Object>();
        for (int type; (type = in.readByte()) != 0; ) {
            var name = in.readUTF();
            map.put(name, payload(in, type));
        }
        return map;
    }

    private static Object payload(DataInputStream in, int type) throws IOException {
        return switch (type) {
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 7 -> {
                var bytes = new byte[in.readInt()];
                in.readFully(bytes);
                yield bytes;
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int element = in.readByte(), size = in.readInt();
                var list = new java.util.ArrayList<Object>();
                for (int i = 0; i < size; i++) list.add(payload(in, element));
                yield list;
            }
            case 10 -> compound(in);
            case 11 -> {
                var values = new int[in.readInt()];
                for (int i = 0; i < values.length; i++) values[i] = in.readInt();
                yield values;
            }
            default -> throw new IOException("Unexpected tag " + type);
        };
    }
}
