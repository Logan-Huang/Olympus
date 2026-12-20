package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ManorRoofTest {
    private record Cell(int x, int y, int z) {}

    @Test void climbOnPaidCoursesAndNeverReachThreeBlocksAboveTheStance() {
        for (String style : StudioHouses.STYLES) for (int width : List.of(11, 15)) {
            var layout = new BuildLayout(Blueprint.cottage(style, width, width == 15 ? 9 : 7, "birch", 0), false);
            assertTrue(EstateRoof.applies(layout));
            for (int side : List.of(1, 2)) {
                var paid = new HashSet<Cell>();
                var solid = new HashSet<Cell>();
                for (var b : layout.local().blocks()) if (b.y() <= 2) {
                    var pos = new Cell(b.x(), b.y(), b.z());
                    paid.add(pos);
                    if (walkable(b)) solid.add(pos);
                }
                for (var b : HouseWork.roofOrder(layout, side)) {
                    int adjacent = b.x() + (side == 1 ? -1 : 1);
                    var feet = EstateRoof.stance(layout, b, adjacent);
                    int x = feet.x(), y = feet.y(), z = feet.z();
                    assertTrue(solid.contains(new Cell(x, y - 1, z)), () -> "Missing step " + feet + " for " + b);
                    assertFalse(paid.contains(new Cell(x, y, z)), () -> "Occupied step " + b);
                    assertFalse(paid.contains(new Cell(x, y + 1, z)), () -> "Low headroom " + b);
                    assertEquals(1, Math.abs(x - b.x()) + Math.abs(z - b.z()));
                    assertTrue(b.y() - y <= 2, () -> "Out-of-reach cap " + b);
                    boolean below = solid.contains(new Cell(b.x(), b.y() - 1, b.z()));
                    boolean vertical = FramePalette.stair(b.item()) || FramePalette.slab(b.item())
                            || HouseEnvelope.log(b.item());
                    assertTrue(below || !vertical && (
                            solid.contains(new Cell(b.x(), b.y(), b.z() + 1))
                            || solid.contains(new Cell(b.x(), b.y(), b.z() - 1))
                            || solid.contains(new Cell(b.x() + 1, b.y(), b.z()))
                            || solid.contains(new Cell(b.x() - 1, b.y(), b.z()))), () -> "Unsupported " + b);
                    var pos = new Cell(b.x(), b.y(), b.z());
                    assertTrue(paid.add(pos));
                    if (walkable(b)) solid.add(pos);
                }
            }
        }
    }

    private static boolean walkable(Blueprint.Block b) {
        return FramePalette.panel(b.item()) || StudioPalette.solid(b.item()) || HouseEnvelope.log(b.item());
    }

    @Test void journalProtectsTheFinialAndOlderTimberWingsResumeInTheirOriginalOrder() {
        var tower = Blueprint.cottage("tide", 15, 9, "oak", 1);
        var peak = tower.blocks().getLast();
        assertTrue(peak.y() >= 10);
        var crew = List.of("Atlas", "Hermes", "Athena");
        var entry = new ProjectJournal.Entry(1, "Tide house", "building", -50, 91, 3,
                tower.width(), tower.depth(), crew, tower.blocks(), List.of());
        assertEquals(peak.y(), tower.surveyTop());
        assertTrue(entry.covers(-50 + peak.x(), 91 + peak.y(), 3 + peak.z()));
        assertFalse(entry.covers(-50 + peak.x(), 92 + peak.y(), 3 + peak.z()));

        var previous = StudioHouses.patterns(11).stream().filter(pattern ->
                pattern.stream().allMatch(b -> b.y() <= 6)).findFirst().orElseThrow();
        for (var gallery : List.of(Blueprint.receipt(11, 7, previous),
                StudioHouses.timber(Blueprint.cottage("tide", 11, 7, "oak", 0)))) {
            var layout = new BuildLayout(gallery, false);
            assertEquals(gallery.surveyTop() > 6, EstateRoof.applies(layout));
            var paid = new java.util.ArrayList<Blueprint.Block>();
            for (int x = 0; x <= layout.center(); x++) paid.addAll(layout.lower(x, java.util.Set.of()));
            var order = HouseWork.roofOrder(layout, 1);
            paid.addAll(order.subList(0, order.size() / 2));
            var partial = new ProjectJournal.Entry(1, "Tide house", "halted", -21, 85, 38,
                    11, 7, crew, gallery.blocks(), paid.stream().map(gallery.blocks()::indexOf).toList());
            var restored = GalleryEntrance.paid(partial);
            assertNotNull(restored);
            assertEquals(new HashSet<>(paid), restored.receipts());
            assertEquals(order, HouseWork.roofOrder(restored.layout(), 1));
        }
    }

    @Test void recordGlazedWindowsWithoutAdmittingGlassOnTheRidge() {
        for (int turns = 0; turns < 4; turns++) {
            var plan = StudioHouses.timber(Blueprint.cottage("briarwest", 15, 9, "birch", turns));
            var glazed = plan.blocks().stream().map(b -> b.role() == Blueprint.Role.WINDOW
                    ? new Blueprint.Block(b.x(), b.y(), b.z(), "glass_pane", b.role()) : b).toList();
            assertNotEquals(plan.blocks(), glazed);
            assertEquals(glazed, Blueprint.receipt(plan.width(), plan.depth(), glazed).blocks());
            var invalid = glazed.stream().map(b -> b.role() == Blueprint.Role.RAILING
                    ? new Blueprint.Block(b.x(), b.y(), b.z(), "glass_pane", b.role()) : b).toList();
            assertThrows(IllegalArgumentException.class, () -> Blueprint.receipt(plan.width(), plan.depth(), invalid));
        }
    }
}
