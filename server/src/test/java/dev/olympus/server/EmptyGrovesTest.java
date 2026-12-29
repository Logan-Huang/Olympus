package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmptyGrovesTest {
    private static final GroveChart.Crown MARK = new GroveChart.Crown(184, -47, 184, 25, 0);

    @Test void thirdSurveyCannotRedispatchTheFirstEmptyChoiceWhenSharedRestExpires() {
        var chart = new GroveChart();
        var tile = new byte[512];
        for (int z = 6; z <= 10; z++) for (int x = 6; x <= 10; x++) {
            int index = (z * 16 + x) * 2;
            tile[index] = (byte) (GroveChart.LEAVES << 1);
            tile[index + 1] = 18; // Y = -47
        }
        chart.update(11, 11, tile);
        var trip = new EmptyGroves();
        trip.begin();
        var selected = chart.choose(191, -51, 208, 360, trip::allows);
        assertEquals(MARK, selected);
        trip.surveyed(selected, 178, 192);
        chart.searched(178, 192, 503);
        assertTrue(trip.allows(MARK), "No completed empty survey yet");
        trip.finish(true);
        trip.begin();
        assertTrue(chart.unavailable(184, 184, 2153));
        trip.finish(true);
        trip.begin();
        assertFalse(chart.unavailable(184, 184, 4546));
        assertNull(chart.choose(178, -51, 197, 4546, trip::allows));
        // Filtering precedes dispatch. A different worker can take this very mark on the same tick.
        assertEquals(MARK, chart.choose(178, -51, 197, 4546, new EmptyGroves()::allows));
    }

    @Test void staleApproachesAndInterruptedOrFailedWorkDoNotCountAsCloseEmptyScans() {
        var trip = new EmptyGroves();
        trip.surveyed(MARK, 184, 184);
        trip.begin(); // cancelled before the survey completed
        trip.surveyed(MARK, 195, 185); // squared distance 122
        trip.finish(true);
        assertTrue(trip.allows(MARK));
        trip.surveyed(MARK, 184, 184);
        trip.finish(false);
        trip.finish(true);
        assertTrue(trip.allows(MARK));
    }

    @Test void changedMarksAndLoggedTilesStayAvailableAndPaymentEndsTheFilter() {
        var trip = new EmptyGroves();
        var logs = new GroveChart.Crown(184, -47, 184, 25, 1);
        trip.surveyed(MARK, 195, 184);
        trip.surveyed(logs, 184, 184);
        trip.finish(true);
        assertFalse(trip.allows(MARK));
        assertTrue(trip.allows(logs));
        assertTrue(trip.allows(new GroveChart.Crown(184, -47, 184, 26, 0)));
        assertTrue(trip.allows(new GroveChart.Crown(184, -46, 184, 25, 0)));
        assertTrue(trip.allows(new GroveChart.Crown(183, -47, 184, 25, 0)));
        trip.disable();
        trip.begin();
        trip.surveyed(MARK, 184, 184);
        trip.finish(true);
        assertTrue(trip.allows(MARK));
    }
}
