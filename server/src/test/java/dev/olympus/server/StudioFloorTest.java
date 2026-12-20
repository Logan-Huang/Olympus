package dev.olympus.server;

import dev.olympus.server.BuildLayout.Point;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class StudioFloorTest {
    @Test void enclosureDoesNotReachTheGardenOrLeaveDirtUnderALamp() {
        for (String style : StudioHouses.STYLES) for (int span : List.of(7, 11, 15)) {
            var base = Blueprint.house(style, span, span == 15 ? 9 : 7, "oak", 0);
            var room = BuildLayout.footprint(base);
            assertTrue(room.size() >= 20, style + span);
            assertEquals(room.size(), new HashSet<>(room).size());
            var name = Character.toUpperCase(style.charAt(0)) + style.substring(1) + " house";
            assertTrue(StudioMasonry.edition(name));
            assertEquals(room, BuildLayout.studioFloor(base, StudioFittings.parts(name, span)));
            var exported = StudioFittings.parts(name, span).stream()
                    .filter(p -> p.job() == StudioFittings.Job.FLOOR && p.height() == -1)
                    .map(p -> new Point(span / 2 + p.across(), p.row())).collect(java.util.stream.Collectors.toSet());
            assertEquals(exported, new HashSet<>(room), style + span);
            assertTrue(room.stream().allMatch(t -> t.x() > 0 && t.x() < span - 1 && t.z() > 0 && t.z() < base.depth() - 1));
            assertTrue(room.contains(new Point(span / 2, 1)));
            for (var b : base.blocks()) if (b.y() == 0 && b.z() > 0) {
                assertEquals(b.role() == Blueprint.Role.LIGHT, room.contains(new Point(b.x(), b.z())), style + b);
            }
            for (int turn = 1; turn < 4; turn++) {
                var rotated = Blueprint.house(style, span, base.depth(), "oak", turn);
                assertEquals(room, BuildLayout.footprint(new BuildLayout(rotated, false).local()));
            }
        }
    }

    @Test void paidFoundationIsNotReplacedOrChargedTwice() {
        assertFalse(StudioMasonry.edition("Rustic house"));
        assertFalse(StudioMasonry.edition("Forest lodge"));
        var house = Blueprint.house("tide", 11, 7, "oak", 0);
        var tiles = BuildLayout.footprint(house);
        var first = tiles.getFirst();
        var paid = new Blueprint.Block(first.x(), -1, first.z(), "oak_planks", Blueprint.Role.FOUNDATION);
        assertEquals(tiles.subList(1, tiles.size()), BuildLayout.footprint(house.onFootings(List.of(paid))));
        var selected = tiles.getLast();
        var limited = List.of(new StudioFittings.Part(StudioFittings.Job.FLOOR, first.x() - 5, -1, first.z()),
                new StudioFittings.Part(StudioFittings.Job.FLOOR, selected.x() - 5, -1, selected.z()),
                new StudioFittings.Part(StudioFittings.Job.FLOOR, 1, -1, -1),
                new StudioFittings.Part(StudioFittings.Job.FLOOR, -5, -1, 2));
        assertEquals(List.of(selected), BuildLayout.studioFloor(house.onFootings(List.of(paid)), limited));
        assertTrue(BuildLayout.footprint(Blueprint.starter("oak")).isEmpty());
    }
}
