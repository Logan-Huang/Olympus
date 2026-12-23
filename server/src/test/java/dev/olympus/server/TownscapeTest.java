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

    @Test void surveyorAcrossTheLaneUsesRotatedDoorCoordinates() {
        for (int turns = 0; turns < 4; turns++) {
            var plan = house.rotate(turns);
            var home = new ProjectJournal.Entry(1, first.name(), "built", 0, 70, 0, 5, 5,
                    first.workers(), plan.blocks(), first.verified());
            var town = new Townscape(List.of(home));
            var e = Townscape.Plot.at(0, 70, 0, 5, 5, plan.door());
            var hall = new BuildLayout(Blueprint.house("medieval", 11, 7, "oak", -1).rotate(turns + 2), false);
            int x = e.doorX() + 3 * e.dx() + e.dz(), z = e.doorZ() + 3 * e.dz() - e.dx();
            var anchor = town.courtAnchor(x, z, hall.center());
            var offset = hall.point(anchor.x(), anchor.z());
            assertEquals(0, town.score(x - offset.x(), 70, z - offset.z(), hall.plan(), 0, 0));
        }
    }

    @Test void plotsLeaveRoomAndPreferSharedFrontage() {
        assertFalse(town.nearStreet(7, 0, 11, 7));
        assertTrue(town.nearStreet(8, 0, 11, 7));
        assertTrue(town.nearStreet(0, -27, 11, 7));
        assertFalse(town.nearStreet(0, -28, 11, 7));
        assertFalse(town.nearStreet(-13, 0, 11, 7));
        assertTrue(town.nearStreet(-13, 0, 7, 11));
        assertEquals(Townscape.REJECT, town.score(7, 70, 0, house, 0, 0));
        assertEquals(Townscape.REJECT, town.score(45, 70, 0, house, 0, 0));
        assertEquals(0, town.score(9, 70, 0, house, 0, 0));
        assertEquals(0, town.score(0, 70, -11, house.rotate(2), 0, 0));
        assertTrue(town.score(0, 70, -11, house, 0, 0) > 0);
        assertTrue(town.score(9, 70, 0, house, 2, 4) > town.score(10, 70, 0, house, 0, 0));
    }

    /** A crew that finds no room moves on, but never to ground where the survey turns down every plot. */
    @Test void anotherPlaceForAHouseStaysWithinReachOfTheStreet() {
        assertTrue(town.reaches(25, 2, 0));
        assertFalse(town.reaches(26, 2, 0));
        assertTrue(town.reaches(2, -20, 0));
        assertFalse(town.reaches(2, -21, 0));
        assertTrue(town.reaches(36, 2, 11));
        assertFalse(town.reaches(20, 40, 11));
        for (int turn = 0; turn < 8; turn++) {
            var side = town.beside(turn);
            assertTrue(town.reaches(side.x(), side.z(), 0), "turn " + turn);
            assertTrue(town.nearStreet(side.x() - 3, side.z() - 3, 7, 7), "turn " + turn);
            assertNotEquals(side, town.beside(turn + 1));
        }
        var nowhere = new Townscape(List.of());
        assertTrue(nowhere.reaches(5000, -5000, 0));
        assertNull(nowhere.beside(1));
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

    @Test void aSurveyKeepsOffGroundAnotherCrewHasReserved() {
        var town = new Townscape(List.of());
        assertTrue(town.nearStreet(4, 4, 7, 7));
        town.avoid((x, z, width, depth) -> Townscape.crowds(0, 0, 7, 7, x, z, width, depth));
        assertFalse(town.nearStreet(4, 4, 7, 7));
        // The path between the walls counts too.
        assertFalse(town.nearStreet(9, 0, 7, 7));
        assertTrue(town.nearStreet(10, 0, 7, 7));
        assertFalse(town.nearStreet(-9, 0, 7, 7));
        assertTrue(town.nearStreet(-10, 0, 7, 7));
        assertTrue(town.nearStreet(0, 10, 7, 7));
    }
}
