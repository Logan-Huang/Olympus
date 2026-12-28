package dev.olympus.server;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StripRoomTest {
    @BeforeAll static void registries() { ClickBench.start(); }

    /** Rows of the first course. A dot is free, a door is D, furniture is c, and a # is a wall. */
    private static StripRoom room(String... rows) {
        return new StripRoom(rows[0].length(), rows.length, new StripRoom.View() {
            @Override public boolean stands(int x, int z) { return ".D".indexOf(rows[z].charAt(x)) >= 0; }
            @Override public boolean waits(int x, int z) { return rows[z].charAt(x) != '#'; }
        });
    }

    @Test void aRoomWithADoorKeepsAPlace() {
        var room = room(
                ".......",
                ".#####.",
                ".#...#.",
                ".#...D.",
                ".#####.",
                ".......");
        assertTrue(room.open(2, 2), "a corner of the floor");
        assertTrue(room.open(3, 3));
    }

    @Test void nobodyGetsIntoARoomWithoutAWayIn() {
        var room = room(
                ".......",
                ".#####.",
                ".#...#.",
                ".#...#.",
                ".#####.",
                ".......");
        assertFalse(room.open(3, 2));
        assertTrue(room.open(1, 2), "the floor under the wall itself is stripped from the yard");
    }

    @Test void aFloorBehindFurnitureHasNoPlace() {
        var room = room(
                "......",
                ".#D##.",
                ".#..#.",
                ".#cc#.",
                ".#cc#.",
                ".#cc#.",
                ".####.");
        assertTrue(room.open(2, 3), "from the free row beside the door");
        assertTrue(room.open(2, 4), "the chest between the two waits as well, and its place is next to the free row");
        assertFalse(room.open(2, 5), "chests all round it, and those between it and the door wait for other blocks");
    }

    /** The default house, whose floor has 58 pieces of stripped spruce. Nobody had found any for 7,000 ticks, and the whole first course waited for them. */
    @Test void theWallsOfTheDefaultHouseDoNotWaitForItsFloor() throws IOException {
        SchematicPlan plan;
        try (var in = Files.newInputStream(Path.of("src/smoke/resources/designs/default.schem"))) {
            plan = SchematicPlan.analyze("default", SchematicFile.read(in, "schem"), List.of(), Map.of());
        }
        int walls = 0, furniture = 0;
        for (int t = 0; t < plan.targets.size(); t++) {
            var target = plan.targets.get(t);
            if (target.y() != 1) continue;
            long waits = Arrays.stream(plan.deps[t]).filter(d -> plan.targets.get(d).item().equals("stripped_spruce_wood")).count();
            if (target.item().equals("cobblestone")) { assertEquals(0, waits, "the wall at " + target.x() + "," + target.z()); walls++; }
            else if (waits > 0) furniture++;
        }
        assertEquals(64, walls);
        assertTrue(furniture > 40, "what stands on such a floor or in the way to it still waits: " + furniture);
    }
}
