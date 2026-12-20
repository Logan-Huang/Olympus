package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class GalleryWingTest {
    private static EntranceReturn restore(BuildLayout layout, Set<Blueprint.Block> receipts) {
        var plan = layout.plan();
        var record = new ProjectJournal.Entry(1, "Rustic house", "halted", -21, 91, 38, plan.width(), plan.depth(),
                List.of("Hermes", "Apollo", "Ares"), plan.blocks(),
                receipts.stream().map(plan.blocks()::indexOf).toList());
        return GalleryEntrance.paid(record);
    }

    @Test void eastSlopeCannotCapTheRidgeWithoutTheWestJambLintel() {
        var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", 3), false);
        var receipts = new HashSet<Blueprint.Block>();
        for (int x = 5; x < 10; x++)
            for (var b : layout.lower(x, x == 5 ? Set.of() : Set.of(x))) receipts.add(layout.world(b));
        assertFalse(GalleryWing.framed(layout, new GalleryFrame(layout, receipts), 2));
        for (var b : layout.lower(4, Set.of())) receipts.add(layout.world(b));
        assertTrue(GalleryWing.framed(layout, new GalleryFrame(layout, receipts), 2));
    }

    @Test void partialSlopeChargesForThreeRungsAndOnlyUnplacedMaterials() {
        var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", 1), false);
        var receipts = new HashSet<Blueprint.Block>();
        for (int x = 0; x < 10; x++)
            for (var b : layout.lower(x, x == 5 ? Set.of() : Set.of(x))) receipts.add(layout.world(b));
        var upper = HouseWork.roofOrder(layout, 1);
        for (var block : upper.subList(0, 12)) receipts.add(layout.world(block));
        var frame = new GalleryFrame(layout, restore(layout, receipts).receipts());
        var cost = new java.util.HashMap<>(layout.cost(1));
        frame.credit(1, cost);
        assertTrue(frame.climb(1));
        assertFalse(frame.climb(2));
        assertEquals(3, cost.get("ladder"));
        assertEquals(upper.size() - 12 + 3 + 1, cost.values().stream().mapToInt(i -> i).sum());
        assertTrue(cost.values().stream().noneMatch(i -> i < 0));
        for (var block : layout.lower(10, Set.of())) receipts.add(layout.world(block));
        assertNotNull(restore(layout, receipts));
    }

    @Test void simultaneousRoofersPayForIndependentAccessAndOnlyTheirOwnUnplacedBlocks() {
        for (int rotation = 0; rotation < 4; ++rotation) {
            var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", rotation), false);
            var receipts = new HashSet<Blueprint.Block>();
            for (int column = 0; column < 11; ++column)
                for (var b : layout.lower(column, Set.of())) receipts.add(layout.world(b));
            for (int side : List.of(1, 2))
                for (var b : HouseWork.roofOrder(layout, side).subList(0, 9 * side)) receipts.add(layout.world(b));
            var restored = restore(layout, receipts);
            assertNotNull(restored);
            var frame = new GalleryFrame(layout, restored.receipts());
            for (int side : List.of(1, 2)) {
                assertTrue(frame.climb(side));
                var cost = new java.util.HashMap<>(layout.cost(side));
                frame.credit(side, cost);
                assertEquals(3, cost.get("ladder"));
                var order = HouseWork.roofOrder(layout, side);
                assertEquals(order.size() - 9 * side + 3 + 1, cost.values().stream().mapToInt(i -> i).sum());
                var gap = new HashSet<>(receipts);
                assertTrue(gap.remove(layout.world(order.get(2))));
                assertNull(restore(layout, gap));
            }
        }
    }

    @Test void aFinishedSlopeWithEitherPorchLightingAndAnOrderedOppositeFrameSurvivesRotation() {
        for (int rotation = 0; rotation < 4; rotation++) for (int side : List.of(1, 2)) {
            var layout = new BuildLayout(Blueprint.house("rustic", 11, 7, "oak", rotation), false);
            var receipts = new HashSet<Blueprint.Block>();
            for (int x = 1; x < 10; ++x)
                for (var b : layout.lower(x, x == 5 ? Set.of() : Set.of(x))) receipts.add(layout.world(b));
            assertEquals(96, receipts.size());
            var frame = new GalleryFrame(layout, receipts);
            assertTrue(GalleryWing.framed(layout, frame, side));
            assertEquals(0, GalleryWing.finished(layout, receipts));
            for (var b : layout.lower(side == 1 ? 0 : 10, Set.of())) receipts.add(layout.world(b));
            assertTrue(new GalleryFrame(layout, restore(layout, receipts).receipts()).climb(side));
            var sequence = HouseWork.roofOrder(layout, side);
            var outOfOrder = new HashSet<>(receipts);
            outOfOrder.add(layout.world(sequence.get(1)));
            assertNull(restore(layout, outOfOrder));
            for (var b : sequence) receipts.add(layout.world(b));
            var restored = restore(layout, receipts);
            assertNotNull(restored);
            assertEquals(side == 1 ? 168 : 188, receipts.size());
            assertEquals(side, GalleryWing.finished(layout, receipts));
            assertEquals(receipts, restored.receipts());
            var light = layout.lower(side == 1 ? 1 : 9, Set.of()).stream()
                    .filter(b -> b.role() == Blueprint.Role.LIGHT).findFirst().orElseThrow();
            receipts.add(layout.world(light));
            assertEquals(receipts, restore(layout, receipts).receipts());
            for (var missing : List.of(HouseWork.roofOrder(layout, side).get(3), layout.lower(5, Set.of()).getFirst(),
                    layout.lower(side == 1 ? 6 : 4, Set.of()).getFirst())) {
                var gap = new HashSet<>(receipts);
                gap.remove(layout.world(missing));
                assertNull(restore(layout, gap));
            }
            receipts.add(layout.world(layout.upper(3 - side).getFirst()));
            assertNull(restore(layout, receipts), "Do not treat a partial second roof as a grounded worker");
        }
    }
}
