package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

final class GalleryFrameTest {
    private Set<Blueprint.Block> paid(BuildLayout layout) {
        return layout.lower(layout.center(), Set.of()).stream().map(layout::world).collect(Collectors.toSet());
    }

    @Test void eachPrefixAndOnlyAnOrderedPrefixCanResume() {
        for (int rotation = 0; rotation < 4; rotation++) {
            var plan = Blueprint.house("rustic", 11, 7, "oak", rotation);
            var layout = new BuildLayout(plan, false);
            var center = paid(layout);
            var placed = new HashSet<>(center);
            for (int column : List.of(4, 6, 3, 7, 2, 8, 1, 9)) {
                for (var cell : layout.lower(column, Set.of(column))) {
                    var world = layout.world(cell);
                    assertTrue(placed.add(world));
                    assertTrue(GalleryFrame.valid(layout, center, placed));
                    var entry = new ProjectJournal.Entry(1, "Rustic house", "halted", -21, 91, 38, plan.width(),
                            plan.depth(), List.of("Artemis", "Apollo", "Athena"), plan.blocks(),
                            placed.stream().map(plan.blocks()::indexOf).toList());
                    assertEquals(placed, GalleryEntrance.paid(entry).receipts());
                }
            }
            var gap = new HashSet<>(placed);
            gap.remove(layout.world(layout.lower(6, Set.of()).getFirst()));
            assertFalse(GalleryFrame.valid(layout, center, gap));
            assertFalse(GalleryFrame.valid(layout, center, Set.of()));
            var earlyTorch = new HashSet<>(placed);
            earlyTorch.add(layout.world(layout.lower(1, Set.of()).stream()
                    .filter(b -> b.role() == Blueprint.Role.LIGHT).findFirst().orElseThrow()));
            assertFalse(GalleryFrame.valid(layout, center, earlyTorch));
            placed.add(layout.world(layout.lower(0, Set.of()).getFirst()));
            assertFalse(GalleryFrame.valid(layout, center, placed));
        }
    }

    @Test void scarceTimberCanPayForAWholeRearPostAndASecondWorkerKeepsBuilding() {
        var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", 1), false);
        var placed = paid(layout);
        for (int column : List.of(4, 3, 6))
            for (var cell : layout.lower(column, Set.of())) placed.add(layout.world(cell));
        assertEquals(30, placed.size());
        var frame = new GalleryFrame(layout, placed);
        var free = CraftPlan.Stack.EMPTY;
        var east = List.of(new CraftPlan.Stack("birch_log", 3), new CraftPlan.Stack("birch_planks", 3),
                new CraftPlan.Stack("birch_fence", 2), new CraftPlan.Stack("stick", 2), free, free, free, free);
        var post = frame.next(2, east);
        assertEquals(7, post.column());
        assertTrue(post.logsMissing() >= 16);
        assertEquals(3, post.cells().size());
        assertTrue(post.cells().stream().allMatch(b -> b.z() == 6 && b.role() == Blueprint.Role.POST));
        for (var cell : post.cells()) frame.verify(cell, layout.world(cell));
        assertTrue(GalleryFrame.valid(layout, paid(layout), frame.receipts()));
        var west = List.of(new CraftPlan.Stack("oak_log", 7), new CraftPlan.Stack("birch_log", 6),
                new CraftPlan.Stack("oak_planks", 27), new CraftPlan.Stack("birch_planks", 12),
                new CraftPlan.Stack("stick", 4), new CraftPlan.Stack("oak_fence", 1), free, free, free, free);
        var next = frame.next(1, west, true);
        assertEquals(2, next.column());
        for (var cell : next.cells()) frame.verify(cell, layout.world(cell));
        assertEquals(42, frame.receipts().size());
        var veranda = frame.next(1, west, true);
        assertEquals(1, veranda.column());
        assertFalse(veranda.cells().stream().anyMatch(c -> c.role() == Blueprint.Role.LIGHT));
        for (var cell : veranda.cells()) frame.verify(cell, layout.world(cell));
        assertTrue(frame.receipts().size() > 42);
        assertTrue(GalleryFrame.valid(layout, paid(layout), frame.receipts()));
        assertNull(frame.next(1, west, true), "Keep the last column for roof access");
        assertEquals(7, frame.next(2, west, true).column());
    }

    @Test void realStockCanPayForAWholeRowWithoutFundingTheEntireWing() {
        var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", 1), false);
        var frame = new GalleryFrame(layout, paid(layout));
        var none = CraftPlan.Stack.EMPTY;
        var timber = List.of(new CraftPlan.Stack("oak_log", 13), new CraftPlan.Stack("birch_log", 4),
                new CraftPlan.Stack("stick", 3), new CraftPlan.Stack("birch_planks", 4), none, none, none, none);
        assertNull(frame.next(0, timber));
        assertNull(frame.next(1, List.of(none, none, none, none, new CraftPlan.Stack("reserved:oak_log", 64))));
        assertNull(frame.next(1, List.of(none, none, none, none, new CraftPlan.Stack("birch_log", 1))));
        assertNull(frame.next(1, List.of(none, none, none, new CraftPlan.Stack("birch_log", 17))));
        var first = frame.next(1, timber);
        assertEquals(4, first.column());
        assertEquals(0, first.kit().logs());
        var budget = new HashMap<>(layout.cost(1));
        frame.credit(1, budget);
        assertEquals(layout.cost(1), budget);
        for (var cell : first.cells()) frame.verify(cell, layout.world(cell));
        assertThrows(IllegalStateException.class, () -> frame.verify(first.cells().getFirst(), layout.world(first.cells().getFirst())));
        frame.credit(1, budget);
        assertEquals(layout.cost(1).values().stream().mapToInt(i -> i).sum() - first.cells().size(),
                budget.values().stream().mapToInt(i -> i).sum());
        var other = new HashMap<>(layout.cost(2));
        frame.credit(2, other);
        assertEquals(layout.cost(2), other);
        assertEquals(3, frame.next(1, timber).column());
        assertEquals(6, frame.next(2, timber).column());
    }
}
