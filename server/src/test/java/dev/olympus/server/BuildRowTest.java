package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class BuildRowTest {
    @Test void crowdedFrontCanStepBackOnceWithoutShiftingIntoDoorLane() {
        var house = TownDesign.founding("japanese", 12, 0);
        for (int turn = 0; turn < 4; turn++) {
            var layout = new BuildLayout(house.plan().rotate(turn), false, house.lockedWood());
            int column = layout.center() - 1;
            var row = layout.lower(column, Set.of());
            var jamb = row.stream().filter(b -> b.x() == column && b.z() == 0 && b.y() == 2)
                    .findFirst().orElseThrow();
            var front = layout.point(column, -1);
            var back = layout.point(column, -2);
            var doorway = layout.point(column + 1, -1);
            assertTrue(layout.blockedFront(jamb, front.x(), front.z()));
            assertFalse(layout.blockedFront(jamb, back.x(), back.z()));
            assertFalse(layout.blockedFront(jamb, doorway.x(), doorway.z()));
            assertFalse(layout.blockedFront(row.getFirst(), front.x(), front.z()));
        }
    }
}
