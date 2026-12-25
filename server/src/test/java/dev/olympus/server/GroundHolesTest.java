package dev.olympus.server;

import dev.olympus.server.CraterPlan.Area;
import dev.olympus.server.CraterPlan.Cell;
import dev.olympus.server.GroundHoles.Column;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** A house of nine by nine at 0, 64, 0 with its floor on grass at 63. */
final class GroundHolesTest {
    private static final Area HOUSE = new Area(0, 64, 0, 9, 9);
    private final Map<Long, Column> ground = new HashMap<>();

    private void set(int x, int z, int y, String block) { ground.put((long) x << 32 | z & 0xffffffffL, new Column(x, z, y, block, true)); }
    private void open(int x, int z, int y) { ground.put((long) x << 32 | z & 0xffffffffL, new Column(x, z, y, "unseen", false)); }
    private void meadow() {
        for (int x = -12; x <= 20; x++) for (int z = -12; z <= 20; z++) set(x, z, 63, "grass_block");
    }
    private List<GroundHoles.Hole> find(Cell... kept) { return GroundHoles.find(ground.values(), List.of(HOUSE), Set.of(kept)::contains); }

    @Test void levelGroundHasNoHoles() {
        meadow();
        assertEquals(List.of(), find());
    }

    @Test void aSingleDugBlockIsFilledToTheRim() {
        meadow();
        set(12, 4, 61, "dirt");
        var hole = find().getFirst();
        assertEquals(List.of(new Cell(12, 62, 4), new Cell(12, 63, 4)), hole.cells());
        assertEquals(63, hole.rim());
        assertEquals("grass_block", hole.top());
        assertEquals(1, find().size());
    }

    @Test void aCraterIsRoundAndShowsBareEarth() {
        meadow();
        for (int x = 11; x <= 15; x++) for (int z = 2; z <= 6; z++) {
            int far = Math.abs(x - 13) + Math.abs(z - 4);
            if (far <= 2) set(x, z, 60 + far, far == 0 ? "copper_ore" : "stone");
        }
        var holes = find();
        assertEquals(1, holes.size());
        assertEquals(3 + 4 * 2 + 8, holes.getFirst().cells().size());
        // Bottom first.
        assertEquals(new Cell(13, 61, 4), holes.getFirst().cells().getFirst());
    }

    @Test void aCraterAgainstTheWallIsClosedByTheWall() {
        meadow();
        for (int z = 3; z <= 5; z++) {
            set(9, z, 60, "stone");
            set(10, z, 61, "dirt");
        }
        var holes = find();
        assertEquals(1, holes.size());
        assertEquals(3 * 3 + 3 * 2, holes.getFirst().cells().size());
    }

    @Test void aFloorNobodySeesIsOnlyFilledAsFarAsKnown() {
        meadow();
        for (int x = 11; x <= 13; x++) set(x, 4, 61, "dirt");
        open(12, 4, 60);
        assertEquals(2 + 3 + 2, find().getFirst().cells().size());
    }

    @Test void naturalSlopesAndSteepBanksStay() {
        for (int x = -12; x <= 20; x++) for (int z = -12; z <= 20; z++) set(x, z, 63 - Math.max(0, x - 10), "grass_block");
        assertEquals(List.of(), find());
        // A cliff of bare stone runs down and out of sight. It holds no water.
        for (int x = 11; x <= 20; x++) for (int z = -12; z <= 20; z++) set(x, z, 58, "stone");
        assertEquals(List.of(), find());
    }

    @Test void aShallowDipThatHasGrownOverIsTheLieOfTheLand() {
        meadow();
        for (int x = 12; x <= 16; x++) for (int z = 2; z <= 6; z++) set(x, z, 62, "grass_block");
        assertEquals(List.of(), find());
        // Two down with gentle steps, all of it grown over.
        for (int x = 13; x <= 15; x++) for (int z = 3; z <= 5; z++) set(x, z, 61, "grass_block");
        assertEquals(List.of(), find());
    }

    @Test void pondsStay() {
        meadow();
        for (int x = 12; x <= 15; x++) for (int z = 2; z <= 5; z++) set(x, z, 62, "water");
        assertEquals(List.of(), find());
        // One dry stony column beside the water belongs to the shore.
        set(16, 3, 61, "stone");
        assertEquals(List.of(), find());
    }

    @Test void aMarkedEntranceStays() {
        meadow();
        for (int z = 2; z <= 5; z++) set(13, z, 63 - z, "stone");
        assertEquals(1, find().size());
        set(12, 3, 64, "torch");
        assertEquals(List.of(), find());
        set(12, 3, 63, "grass_block");
        set(13, 4, 59, "ladder");
        assertEquals(List.of(), find());
        set(13, 4, 59, "stone_stairs");
        assertEquals(List.of(), find());
    }

    @Test void aPlayersPitStays() {
        meadow();
        for (int x = 12; x <= 15; x++) for (int z = 2; z <= 4; z++) set(x, z, 60, "stone");
        assertEquals(List.of(), find());
        // The same place torn open unevenly is no pit any more.
        set(12, 2, 62, "dirt");
        set(15, 4, 61, "dirt");
        assertEquals(1, find().size());
        // What a human dug there keeps it open.
        assertEquals(List.of(), find(new Cell(13, 61, 3)));
    }

    @Test void deepShaftsAndQuarriesStay() {
        meadow();
        set(12, 4, 40, "stone");
        assertEquals(List.of(), find());
        meadow();
        for (int x = 10; x <= 19; x++) for (int z = -5; z <= 9; z++) set(x, z, 60 + (x + z & 1), "stone");
        assertEquals(List.of(), find());
    }

    @Test void onlyTheYardIsAnybodysBusiness() {
        for (int x = 60; x <= 80; x++) for (int z = 0; z <= 20; z++) set(x, z, 63, "grass_block");
        set(70, 10, 61, "dirt");
        assertEquals(List.of(), find());
        assertEquals(1, GroundHoles.find(ground.values(), List.of(HOUSE, new Area(62, 64, 4, 5, 5)), c -> false).size());
    }

    @Test void groundThatHasNotBeenSeenAllRoundWaits() {
        meadow();
        set(12, 4, 61, "dirt");
        ground.remove((long) 13 << 32 | 4);
        assertEquals(List.of(), find());
    }

    @Test void nameOnlySoManyHolesAtOnce() {
        meadow();
        for (int x = 10; x <= 18; x += 2) for (int z = -8; z <= 18; z += 2) set(x, z, 62, "dirt");
        assertEquals(GroundHoles.MOST, find().size());
        assertEquals(GroundHoles.MOST, find().stream().map(h -> h.cells().getFirst()).collect(Collectors.toSet()).size());
    }
}
