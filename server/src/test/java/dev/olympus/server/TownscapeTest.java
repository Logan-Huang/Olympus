package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

final class TownscapeTest {
    private final Blueprint house = Blueprint.house("medieval", 5, 5, "birch", -1);
    private final ProjectJournal.Entry first = new ProjectJournal.Entry(1, "Medieval house", "built",
            0, 70, 0, 5, 5, List.of("Atlas", "Apollo", "Hermes"), house.blocks(),
            IntStream.range(0, house.blocks().size()).boxed().toList());
    private final Townscape town = new Townscape(List.of(first));

    @Test void plotsLeaveRoomAndPreferSharedFrontage() {
        assertEquals(Townscape.REJECT, town.score(7, 70, 0, house, 0, 0));
        assertEquals(Townscape.REJECT, town.score(45, 70, 0, house, 0, 0));
        assertEquals(0, town.score(9, 70, 0, house, 0, 0));
        assertEquals(0, town.score(0, 70, -11, house.rotate(2), 0, 0));
        assertTrue(town.score(0, 70, -11, house, 0, 0) > 0);
        assertTrue(town.score(9, 70, 0, house, 2, 4) > town.score(10, 70, 0, house, 0, 0));
    }

    @Test void queueVariesTheSilhouetteAndKeepsTheTownTimber(@TempDir Path root) {
        try (var settlement = new Settlement(root.resolve("town.json"), first)) {
            settlement.expand(1);
            var plan = settlement.next();
            assertTrue(plan.expansion());
            assertEquals("Rustic house", plan.name());
            assertEquals("birch_door", plan.plan().door().item());
            assertTrue(plan.plan().automatic());
        }
    }
}
