package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class EntranceReturnTest {
    @Test void studioCottageResumesOnlyAfterItsTenFootingsAndEntranceArePaid() {
        var footings = IntStream.range(0, 10).mapToObj(i -> new Blueprint.Block(i % 4, -1,
                4 + i / 4, "oak_planks", Blueprint.Role.FOUNDATION)).toList();
        for (int rotation = 0; rotation < 4; rotation++) {
            var plan = StudioHouses.local(Blueprint.house("hearthwest", 7, 7, "oak", rotation), "oak").onFootings(footings);
            var layout = new BuildLayout(plan, false, true);
            var paid = layout.local().blocks().stream().filter(b -> b.y() < 0 || b.y() <= 2 && layout.lowerColumn(b) == 3)
                    .map(layout::world).map(plan.blocks()::indexOf).toList();
            assertEquals(14, paid.size());
            for (int n = 0; n <= paid.size(); n++) {
                var entry = new ProjectJournal.Entry(1, "Hearthwest house", "halted", -13, 94, 17, 7, 7,
                        List.of("Artemis", "Hephaestus", "Iris"), plan.blocks(), paid.subList(0, n), null, true);
                var restart = GalleryEntrance.paid(entry);
                if (n < paid.size()) assertNull(restart);
                else {
                    assertEquals(14, restart.receipts().size());
                    assertEquals(plan.blocks(), restart.layout().plan().blocks());
                    assertTrue(restart.layout().lockedWood());
                    assertTrue(restart.temporary().isEmpty());
                }
            }
        }
    }

    private static ProjectJournal.Entry entry(Blueprint plan, List<Integer> paid) {
        return new ProjectJournal.Entry(1, "Rustic house", "halted", -13, 94, 17, 7, 7,
                List.of("Artemis", "Atlas", "Apollo"), plan.blocks(), paid);
    }

    @Test void upgradeRetainsNineFootingsBothEndTrimsAndTheDoorAndCanRestartAgain() {
        var foundation = IntStream.range(0, 9).mapToObj(i -> new Blueprint.Block(i / 3, -1,
                4 + i % 3, "oak_planks", Blueprint.Role.FOUNDATION)).toList();
        for (int rotation = 0; rotation < 4; rotation++) {
            var plan = Blueprint.receipt(7, 7, HouseStyle.generate("rustic", 7, 7, "oak"))
                    .onFootings(foundation).rotate(rotation);
            var layout = new BuildLayout(plan, false);
            var paid = layout.local().blocks().stream().filter(b -> b.y() < 0 || b.x() == 3 && b.y() <= 2)
                    .map(layout::world).map(plan.blocks()::indexOf).toList();
            var upgraded = EntranceReturn.from(entry(plan, paid));
            assertEquals(19, paid.size());
            assertEquals(14, upgraded.receipts().size());
            assertFalse(upgraded.westComplete());
            assertEquals(5, upgraded.temporary().size());
            assertTrue(upgraded.receipts().contains(plan.door()));
            var tall = upgraded.layout().plan();
            assertTrue(tall.raised());
            assertEquals(157, tall.blocks().size());
            var remaining = upgraded.receipts().stream().map(tall.blocks()::indexOf).toList();
            var restart = EntranceReturn.from(entry(tall, remaining));
            assertEquals(upgraded.receipts(), restart.receipts());
            assertTrue(restart.temporary().isEmpty());
            assertFalse(restart.westComplete());
            assertThrows(IllegalArgumentException.class, () -> EntranceReturn.from(entry(plan, paid.subList(1, paid.size()))));
            var changed = new java.util.ArrayList<>(paid);
            changed.add(IntStream.range(0, plan.blocks().size()).filter(i -> !paid.contains(i)).findFirst().orElseThrow());
            assertThrows(IllegalArgumentException.class, () -> EntranceReturn.from(entry(plan, changed)));
        }
    }

    @Test void onlyACompleteWestWingCanFollowTheEntrance() {
        var foundations = IntStream.range(0, 9).mapToObj(i -> new Blueprint.Block(i / 3, -1,
                4 + i % 3, "oak_planks", Blueprint.Role.FOUNDATION)).toList();
        for (int turns = 0; turns < 4; turns++) {
            var plan = Blueprint.house("rustic", 7, 7, "oak", turns).onFootings(foundations);
            var layout = new BuildLayout(plan, false);
            var paid = layout.local().blocks().stream().filter(b -> b.y() < 0 || b.x() < 3
                    || b.x() == 3 && b.y() <= 2).map(layout::world).map(plan.blocks()::indexOf).toList();
            assertEquals(75, paid.size());
            var restored = EntranceReturn.from(entry(plan, paid.reversed()));
            assertTrue(restored.westComplete());
            assertTrue(restored.temporary().isEmpty());
            assertEquals(plan.blocks(), restored.layout().plan().blocks());
            assertEquals(75, restored.receipts().size());
            assertTrue(restored.receipts().contains(plan.door()));
            var east = layout.local().blocks().stream().filter(b -> b.y() >= 0 && (b.x() > 3 || b.x() == 3 && b.y() > 2))
                    .map(layout::world).map(plan.blocks()::indexOf).toList();
            assertEquals(82, east.size());
            // Missing foundation, entry, lintel, wall, window, deck or cap is always a refusal.
            for (int index = 0; index < paid.size(); index++) {
                var partial = new java.util.ArrayList<>(paid);
                partial.remove(index);
                assertThrows(IllegalArgumentException.class, () -> EntranceReturn.from(entry(plan, partial)));
                partial.add(east.get(index % east.size()));
                assertThrows(IllegalArgumentException.class, () -> EntranceReturn.from(entry(plan, partial)));
            }
            for (int i : east) {
                var extra = new java.util.ArrayList<>(paid);
                extra.add(i);
                assertThrows(IllegalArgumentException.class, () -> EntranceReturn.from(entry(plan, extra)));
            }
        }
    }

    @Test void newPaidEntranceBeforeLintelHasNoCompletedWing() {
        var plan = Blueprint.house("rustic", 7, 7, "oak", 0).onFootings(List.of(
                new Blueprint.Block(3, -1, 0, "oak_planks", Blueprint.Role.FOUNDATION)));
        var paid = IntStream.range(0, plan.blocks().size()).filter(i -> {
            var b = plan.blocks().get(i);
            return b.y() < 0 || b.x() == 3 && (b.y() <= 2 && b.z() == 6 || b.role() == Blueprint.Role.DOOR);
        }).boxed().toList();
        assertEquals(5, paid.size());
        assertFalse(EntranceReturn.from(entry(plan, paid)).westComplete());
    }
}
