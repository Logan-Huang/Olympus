package dev.olympus.server;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutcropChartTest {
    private static final UUID FIRST = new UUID(0, 0), SECOND = new UUID(0, 1);
    private static byte[] pixels(int count, int relief) {
        byte[] pixels = new byte[512];
        for (int i = 0; i < count; ++i) {
            int stone = (11 << 9) | (65 + 63 + (i == 0 ? relief : 0));
            pixels[2 * i] = (byte) (stone >> 8);
            pixels[2 * i + 1] = (byte) stone;
        }
        return pixels;
    }

    @Test void keepsStoneOnTreelessTilesAndChecksPermissionBeforeSuggestingIt() {
        var chart = new GroveChart();
        chart.update(2, 0, pixels(8, 3));
        chart.update(0, -1, pixels(4, 0));
        var rock = chart.outcrops;
        assertEquals(-90, rock.route(FIRST, 0, 64, 0, 0, p -> true).bearing());
        assertEquals(180, rock.route(FIRST, 0, 64, 0, 1, p -> p.x() != 32).bearing());
        chart.forget(2, 0);
        assertEquals(180, rock.route(FIRST, 0, 64, 0, 2, p -> true).bearing());
        chart.update(0, -1, pixels(3, 0));
        assertEquals(0, rock.route(FIRST, 0, 64, 0, 3, p -> true).bearing());
    }

    @Test void avoidsCyclingAtASearchedOutcropWithoutHidingItFromOtherMiners() {
        var chart = new OutcropChart();
        chart.update(1, 0, pixels(16, 5));
        chart.update(0, -2, pixels(12, 2));
        chart.route(FIRST, 16, 64, 0, 10, p -> true);
        var route = chart.route(FIRST, 0, 64, 0, 30, p -> true);
        assertTrue(route.penalty(16, 0) > route.penalty(0, -32));
        assertEquals(180, route.bearing());
        assertEquals(-90, chart.route(SECOND, 0, 64, 0, 30, p -> true).bearing());
        assertEquals(-90, chart.route(FIRST, 0, 64, 0, 4000, p -> true).bearing());
        for (int i = 1; i <= 50; ++i) assertTrue(chart.route(FIRST, 0, 64, 0, 4000 + i, p -> true).recent().size() <= 24);
    }
}
