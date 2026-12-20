package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class CourtyardTest {
    private static final Blueprint GALLERY = Blueprint.house("medieval", 11, 7, "birch", 0);
    private static final Blueprint LODGE = Blueprint.house("lodge", 15, 9, "spruce", 2);
    private static final Blueprint START = Blueprint.starter("oak");

    private static ProjectJournal.Entry home(Blueprint b, int x, int y, int z) {
        return new ProjectJournal.Entry(1, "House", "built", x - b.door().x(), y, z - b.door().z(),
                b.width(), b.depth(), List.of("Atlas", "Hermes", "Athena"), b.blocks(),
                IntStream.range(0, b.blocks().size()).boxed().toList());
    }

    @Test void staggeredThresholdsStillHaveOneUnbrokenWalkableLane() {
        for (int rotation = 0; rotation < 4; rotation++) {
            var b = GALLERY.rotate(rotation);
            var first = home(b, 25, 70, -35);
            var a = Townscape.Plot.at(first.x(), 70, first.z(), first.width(), first.depth(), b.door());
            for (int gap : new int[]{6, 7, 8, 9}) for (int jog = -2; jog <= 2; jog++) {
                int x = 25 + (gap + 1) * a.dx() - jog * a.dz();
                int z = -35 + (gap + 1) * a.dz() + jog * a.dx();
                var second = home(LODGE.rotate(rotation), x, 70 + Integer.signum(jog), z);
                var route = Courtyard.from(List.of(first, second));
                assertNotNull(route);
                var seen = new HashSet<Courtyard.Tile>();
                var previous = route.first().feet();
                assertEquals("birch_door", route.first().item());
                assertEquals("spruce_door", route.last().item());
                assertEquals(gap + Math.abs(jog), route.path().size());
                int climb = 0;
                for (var tile : route.path()) {
                    assertTrue(seen.add(tile));
                    assertEquals(1, Math.abs(previous.x() - tile.x()) + Math.abs(previous.z() - tile.z()));
                    climb += Math.abs(previous.y() - tile.y());
                    previous = tile;
                    assertFalse(first.covers(tile.x(), tile.y(), tile.z()));
                    assertFalse(second.covers(tile.x(), tile.y(), tile.z()));
                }
                assertEquals(Math.abs(second.y() - first.y()), climb);
                assertEquals(new Courtyard.Tile(x - a.dx(), second.y(), z - a.dz()), previous);
                assertEquals(2, route.edges().size());
                for (var edge : route.edges()) {
                    assertTrue(seen.add(edge.inner()));
                    assertTrue(seen.add(edge.outer()));
                }
            }
        }
    }

    @Test void avoidsBothWorkbenchPadsAndTheSharedChestInTheDistrict() {
        var starter = home(START, 0, -60, 4);
        var gallery = home(GALLERY.rotate(2), -2, -60, -3);
        var route = Courtyard.from(List.of(gallery, starter));
        assertNotNull(route);
        assertEquals(8, route.path().size());
        var work = new HashSet<>(route.path());
        for (var e : route.edges()) {
            work.add(e.inner());
            work.add(e.outer());
        }
        for (int side : new int[]{-2, 2}) {
            assertFalse(work.contains(new Courtyard.Tile(side, -60, 2)));
            assertFalse(work.contains(new Courtyard.Tile(side, -60, 1)));
            assertFalse(work.contains(new Courtyard.Tile(-2 + side, -60, 0)));
        }
    }

    @Test void unrelatedOrUnsafeHousesCannotStartAPath() {
        var a = home(GALLERY, 0, 70, 0);
        var b = home(LODGE, 0, 70, -7);
        var stopped = new ProjectJournal.Entry(1, b.name(), "halted", b.x(), b.y(), b.z(), b.width(), b.depth(),
                b.workers(), b.cells(), List.of(0));
        assertNull(Courtyard.from(List.of(a)));
        assertNull(Courtyard.from(List.of(a, stopped)));
        assertNull(Courtyard.from(List.of(stopped, a, b)));
        assertNull(Courtyard.from(List.of(a, home(LODGE, 0, 72, -7))));
        assertNull(Courtyard.from(List.of(a, home(LODGE, 0, 70, -6))));
        assertNull(Courtyard.from(List.of(a, home(LODGE, 0, 70, -11))));
        assertNull(Courtyard.from(List.of(a, home(LODGE, 3, 70, -7))));
        assertNull(Courtyard.from(List.of(a, home(GALLERY, 0, 70, -14))));
        assertNull(Courtyard.from(List.of(a, b, home(START, 0, 70, -5))));
        assertNull(Courtyard.from(List.of(home(START, 0, 70, 0), home(START.rotate(2), 0, 70, -7))));
    }

    @Test void feasibleCourtBeatsSharedStreetButCannotOverrideTheSurvey() {
        var town = new Townscape(List.of(home(START, 0, 70, 0)));
        int lane = town.score(-5, 70, -13, GALLERY.rotate(2), 0, 0);
        int street = town.score(6, 70, 0, GALLERY, 0, 0);
        assertEquals(0, lane);
        assertTrue(lane < street);
        assertTrue(street < town.score(-5, 70, -13, GALLERY.rotate(2), 3, 0));
        assertEquals(Townscape.REJECT, town.score(1, 70, 0, GALLERY, 0, 0));
    }
}
