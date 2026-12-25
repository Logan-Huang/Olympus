package dev.olympus.server;

import dev.olympus.server.DoorSteps.Exit;
import dev.olympus.server.DoorSteps.Is;
import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class DoorStepsTest {
    @BeforeAll static void registries() { VanillaBook.blocks(); }

    /** A room of 9 by 7 with a floor, walls of three blocks and a roof. The doorways are cells of the wall. */
    private record Room(Set<Cell> gaps, Map<Cell, Boolean> more, int w, int l) implements DoorSteps.Drawing {
        Room(Cell... gaps) { this(Set.of(gaps), Map.of(), 9, 7); }
        @Override public int width() { return w; }
        @Override public int length() { return l; }
        @Override public boolean block(int x, int y, int z) {
            var set = more.get(new Cell(x, y, z));
            if (set != null) return set;
            if (x < 0 || z < 0 || x > 8 || z > 6 || y < 0 || y > 4) return false;
            if (y == 0 || y == 4) return true;
            return (x == 0 || z == 0 || x == 8 || z == 6) && !gaps.contains(new Cell(x, y, z)) ;
        }
        @Override public boolean air(int x, int y, int z) { return x >= 0 && z >= 0 && x < w && z < l && y >= 0 && y <= 4 && !block(x, y, z); }
        @Override public boolean covered(int x, int y, int z) { return x >= 0 && z >= 0 && x <= 8 && z <= 6 && y < 4; }
    }

    private static Room door(int x, int z) { return new Room(new Cell(x, 1, z), new Cell(x, 2, z)); }

    /** Ground whose highest block in each column lies one under this height. Only what shows is known until somebody digs. */
    private static final class Hill implements DoorSteps.View {
        final IntBinaryOperator height;
        final Set<Cell> dug = new HashSet<>();
        final Map<Cell, Is> odd = new HashMap<>();
        final Set<Cell> water = new HashSet<>(), fresh = new HashSet<>();
        Hill(IntBinaryOperator height) { this.height = height; }
        boolean solid(Cell c) { return c.y() < height.applyAsInt(c.x(), c.z()) && !dug.contains(c); }
        boolean shows(Cell c) {
            for (int[] n : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {0, 0, -1}}) if (!solid(c.offset(n[0], n[1], n[2]))) return true;
            return false;
        }
        @Override public Is at(Cell c) {
            if (odd.containsKey(c)) return odd.get(c);
            return !solid(c) ? Is.OPEN : shows(c) && !fresh.contains(c) ? Is.EARTH : Is.UNSEEN;
        }
        @Override public boolean wet(Cell c) { return water.contains(c); }
        @Override public String why(Cell c) { return "planks"; }

        /** Digs like the crew: whatever shows, look again, until nothing is left. Returns what went, or null when refused. */
        Set<Cell> dig(Exit exit) {
            var way = new HashSet<Cell>();
            for (int turn = 0; turn < 30; turn++) {
                var stair = DoorSteps.stair(exit, this, way);
                if (stair.refused() != null) return null;
                assertFalse(stair.unseen());
                if (stair.cells().isEmpty()) return dug;
                way.addAll(stair.way());
                var now = stair.cells().stream().filter(c -> at(c) == Is.EARTH).toList();
                assertFalse(now.isEmpty() && fresh.isEmpty(), "Somebody can always go on");
                // A cell that this uncovers is seen one turn later.
                var hidden = stair.cells().stream().filter(c -> !shows(c)).toList();
                fresh.clear();
                dug.addAll(now);
                fresh.addAll(hidden);
            }
            return fail("never done");
        }

        /** Whether a body gets from the doorway to the top of the hill straight on, by steps of one block. */
        boolean climbs(Exit exit) {
            int feet = exit.feet();
            boolean jump = exit.jump();
            for (int out = 0; out <= DoorSteps.FAR + 1; out++) {
                int x = exit.x() + out * exit.dx(), z = exit.z() + out * exit.dz(), next = feet + 1;
                while (next > 0 && !solid(new Cell(x, next - 1, z))) next--;
                if (solid(new Cell(x, next, z)) || solid(new Cell(x, next + 1, z)) || next > feet && !jump) return false;
                // The head of whoever jumps up needs room over the place they jump from.
                if (next > feet && out > 0 && solid(new Cell(x - exit.dx(), feet + 2, z - exit.dz()))) return false;
                feet = next;
                jump = true;
            }
            return true;
        }
    }

    private static Exit only(DoorSteps.Drawing house) {
        var exits = DoorSteps.exits(house);
        assertEquals(1, exits.size(), exits.toString());
        return exits.getFirst();
    }

    @Test void aDoorwayInTheWallLeadsStraightOut() {
        assertEquals(new Exit(4, -1, 0, -1, 1, false), only(door(4, 0)));
        assertEquals(new Exit(4, 7, 0, 1, 1, false), only(door(4, 6)));
        assertEquals(new Exit(-1, 3, -1, 0, 1, false), only(door(0, 3)));
        assertEquals(new Exit(9, 3, 1, 0, 1, false), only(door(8, 3)));
        assertEquals(List.of(), DoorSteps.exits(new Room()), "No doorway, no steps");
        assertEquals(List.of(), DoorSteps.exits(new Room(new Cell(3, 2, 0))), "A window is none");
    }

    @Test void aDoorwayBesideACornerIsOneToo() {
        assertEquals(new Exit(1, -1, 0, -1, 1, false), only(door(1, 0)));
        assertEquals(new Exit(7, 7, 0, 1, 1, false), only(door(7, 6)));
        var hill = new Hill((x, z) -> z < 0 ? 4 : 0);
        assertEquals(Set.of(new Cell(1, 1, -1), new Cell(1, 2, -1), new Cell(1, 3, -1), new Cell(1, 2, -2), new Cell(1, 3, -2), new Cell(1, 3, -3)),
                hill.dig(only(door(1, 0))));
    }

    @Test void banksOfOneToFiveBlocksGetAStairFrontAndBack() {
        // One, one and two, ... blocks for each step: 1, 3, 6, 10, 15.
        int[] blocks = {0, 1, 3, 6, 10, 15};
        for (int z : new int[]{0, 6}) for (int high = 0; high <= 5; high++) {
            int bank = high;
            var exit = only(door(4, z));
            var hill = new Hill((x, zz) -> zz < 0 || zz > 6 ? 1 + bank : 0);
            assertEquals(high == 0, hill.climbs(exit), "The bank of " + high + " shuts the house");
            var dug = hill.dig(exit);
            assertEquals(blocks[high], dug.size(), "bank " + high);
            assertTrue(hill.climbs(exit), "bank " + high);
            for (var c : dug) {
                assertEquals(4, c.x(), "Only as wide as the doorway");
                int out = z == 0 ? -c.z() : c.z() - 6;
                assertTrue(out >= 1 && out <= DoorSteps.FAR && c.y() >= out, "One block up for each block outwards: " + c);
            }
        }
    }

    @Test void nothingIsDugOnTheFlatOrWhereTheGroundFallsAway() {
        for (int ground = -3; ground <= 1; ground++) {
            int g = ground;
            assertEquals(Set.of(), new Hill((x, z) -> g).dig(only(door(4, 0))), "ground " + g);
        }
        // A bank further out that one walks round.
        assertEquals(Set.of(), new Hill((x, z) -> z < -1 && x == 4 ? 4 : 1).dig(only(door(4, 0))));
    }

    @Test void aBankOneBlockAwayThatShutsTheDoorIsStillCutThrough() {
        // One column before the doorway is open by nature, or was dug before a restart.
        var hill = new Hill((x, z) -> z == -1 && x == 4 ? 1 : z < 0 ? 4 : 0);
        var exit = only(door(4, 0));
        assertFalse(hill.climbs(exit));
        assertFalse(hill.dig(exit).isEmpty());
        assertTrue(hill.climbs(exit));
    }

    @Test void aBankThatIsTooHighOrTooWideStays() {
        assertNull(new Hill((x, z) -> z < 0 ? 7 : 0).dig(only(door(4, 0))));
        assertTrue(DoorSteps.stair(only(door(4, 0)), new Hill((x, z) -> z < 0 ? 7 : 0), Set.of()).refused().contains("high"));
        // It rises as fast as the stair.
        assertNull(new Hill((x, z) -> z < 0 ? 2 - z : 0).dig(only(door(4, 0))));
    }

    @Test void oneCellThatNobodyMayDigKeepsTheWholeBank() {
        for (var at : List.of(new Cell(4, 1, -1), new Cell(4, 3, -1), new Cell(4, 2, -2))) {
            var hill = new Hill((x, z) -> z < 0 ? 4 : 0);
            hill.odd.put(at, Is.SHUT);
            assertEquals("planks", DoorSteps.stair(only(door(4, 0)), hill, Set.of()).refused());
            assertEquals(Set.of(), hill.dug);
        }
        // Beside the stair and high over it there may be anything.
        var hill = new Hill((x, z) -> z < 0 ? 4 : 0);
        hill.odd.put(new Cell(5, 2, -1), Is.SHUT);
        hill.odd.put(new Cell(4, 6, -1), Is.SHUT);
        assertNotNull(hill.dig(only(door(4, 0))));
    }

    @Test void waterBesideTheStairKeepsTheBank() {
        for (var at : List.of(new Cell(5, 2, -1), new Cell(4, 2, -3), new Cell(4, 0, -1))) {
            var hill = new Hill((x, z) -> z < 0 ? 4 : 0);
            hill.water.add(at);
            assertTrue(DoorSteps.stair(only(door(4, 0)), hill, Set.of()).refused().contains("water"), at.toString());
        }
        var far = new Hill((x, z) -> z < 0 ? 4 : 0);
        far.water.add(new Cell(7, 2, -1));
        assertNotNull(far.dig(only(door(4, 0))));
    }

    @Test void nobodyDigsBeforeTheGroundHasBeenSeen() {
        var hill = new Hill((x, z) -> z < 0 ? 4 : 0);
        for (int y = 1; y < 8; y++) hill.odd.put(new Cell(4, y, -2), Is.UNSEEN);
        assertTrue(DoorSteps.stair(only(door(4, 0)), hill, Set.of()).unseen());
    }

    @Test void theWayGoesOnOverAPorchAndDownItsSteps() {
        // Two rows more than the room at the front: a porch of one block and a step down to the lawn.
        var more = new HashMap<Cell, Boolean>();
        var house = new Room(Set.of(new Cell(4, 1, 6), new Cell(4, 2, 6)), more, 9, 9);
        for (int x = 0; x < 9; x++) more.put(new Cell(x, 0, 7), true);
        assertEquals(new Exit(4, 9, 0, 1, 0, true), only(house));
        // A parapet across the porch leads nowhere.
        for (int x = 0; x < 9; x++) more.put(new Cell(x, 1, 7), true);
        for (int x = 0; x < 9; x++) more.put(new Cell(x, 2, 7), true);
        assertEquals(List.of(), DoorSteps.exits(house));
    }

    @Test void aPlotIsJudgedByTheMapBeforeAnybodyDigs() {
        var exits = DoorSteps.exits(new Room(new Cell(4, 1, 0), new Cell(4, 2, 0), new Cell(4, 1, 6), new Cell(4, 2, 6)));
        assertEquals(2, exits.size());
        // The corner of the house lies at 100, 64, 200. On the flat one stands one block over its lowest layer.
        assertEquals(List.of(), DoorSteps.shut(exits, (x, z) -> 65, 100, 64, 200));
        assertEquals(List.of(), DoorSteps.shut(exits, (x, z) -> z < 200 ? 70 : 65, 100, 64, 200), "Five blocks over the floor");
        var shut = DoorSteps.shut(exits, (x, z) -> z < 200 ? 71 : 65, 100, 64, 200);
        assertEquals("The door on the north side lies behind earth, and the crew digs no steps there: the bank is more than 5 blocks high.", DoorSteps.told(shut));
        assertEquals(2, DoorSteps.shut(exits, (x, z) -> 71, 100, 64, 200).size(), "No way in at all");
        assertEquals("", DoorSteps.told(List.of()));
        // Nothing is concluded from ground nobody knows, and nobody digs beside water.
        assertEquals(List.of(), DoorSteps.shut(exits, (x, z) -> DistrictLayout.UNKNOWN, 100, 64, 200));
        assertEquals(1, DoorSteps.shut(exits, (x, z) -> z < 200 ? x == 104 ? 67 : DistrictLayout.WATER : 65, 100, 64, 200).size());
    }

    @Test void theExampleHousesHaveDoorwaysThatAreFound() throws IOException {
        for (var name : List.of("cottage", "lodge", "villa", "teahouse", "lighthouse")) try (var in = DoorStepsTest.class.getResourceAsStream("/studio/" + name + ".schem")) {
            var plan = SchematicPlan.analyze(name, SchematicFile.read(in, "schem"), VanillaBook.RECIPES, Map.of());
            var exits = DoorSteps.exits(DoorSteps.of(plan));
            assertFalse(exits.isEmpty(), name);
        }
    }

    @Test void theWayOutOfADoorIsNoPlaceForAPit() {
        var doors = java.util.List.of(new DoorSteps.Exit(7, -1, 0, -1, 1, true), new DoorSteps.Exit(15, 4, 1, 0, 1, true));
        assertTrue(DoorSteps.lane(doors, 7, -1));
        assertTrue(DoorSteps.lane(doors, 8, -7), "beside it, since people do not walk along a line");
        assertTrue(DoorSteps.lane(doors, 20, 3));
        assertFalse(DoorSteps.lane(doors, 9, -7));
        assertFalse(DoorSteps.lane(doors, 7, 3), "inside");
        assertFalse(DoorSteps.lane(doors, 7, -1 - EarthLoad.FARTHEST - 1));
        assertFalse(DoorSteps.lane(java.util.List.of(), 7, -1));
    }
}
