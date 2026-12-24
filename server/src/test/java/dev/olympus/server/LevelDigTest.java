package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class LevelDigTest {
    private final Map<Long, Integer> heights = new HashMap<>();

    private int top(int x, int z) {
        return Math.max(Math.abs(x), Math.abs(z)) > 6 ? LevelDig.UNKNOWN : heights.getOrDefault((long) x << 32 | z & 0xffffffffL, 63);
    }
    private void set(int x, int z, int y) { heights.put((long) x << 32 | z & 0xffffffffL, y); }

    @Test void neverDeepensAHole() {
        assertTrue(LevelDig.allowed(new Cell(0, 63, 0), this::top));
        set(0, 0, 62);
        // The floor of a hole has higher sides. Its rim may go: then the hole becomes a wider step.
        assertFalse(LevelDig.allowed(new Cell(0, 62, 0), this::top));
        assertTrue(LevelDig.allowed(new Cell(1, 63, 0), this::top));
    }

    @Test void bumpsGoFirstThenTheEdgeOfTheLayer() {
        set(3, 3, 64);
        set(0, 0, 62);
        assertEquals(4, LevelDig.score(new Cell(3, 64, 3), this::top));
        assertEquals(1, LevelDig.score(new Cell(1, 63, 0), this::top));
        assertEquals(0, LevelDig.score(new Cell(-3, 63, -3), this::top));
        // Beside the bump the ground is lower than its neighbour, so the bump has to go first.
        assertFalse(LevelDig.allowed(new Cell(2, 63, 3), this::top));
    }

    @Test void groundNobodySeesIsNotTouched() {
        assertFalse(LevelDig.allowed(new Cell(6, 63, 0), this::top));
        assertEquals(0, LevelDig.score(new Cell(6, 63, 0), this::top));
    }

    @Test void aLongDigLeavesStepsOfOneBlock() {
        // Twenty-five loads by the rule from the same place.
        for (int n = 0; n < 25; n++) {
            Cell best = null;
            int most = -1;
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                var at = new Cell(x, top(x, z), z);
                if (!LevelDig.allowed(at, this::top) || LevelDig.score(at, this::top) <= most) continue;
                most = LevelDig.score(at, this::top);
                best = at;
            }
            assertNotNull(best);
            set(best.x(), best.z(), best.y() - 1);
        }
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            assertTrue(Math.abs(top(x, z) - top(x + 1, z)) <= 1 && Math.abs(top(x, z) - top(x, z + 1)) <= 1, x + " " + z);
            assertTrue(top(x, z) >= 62, "Dug a second layer while the first had room");
        }
    }
}
