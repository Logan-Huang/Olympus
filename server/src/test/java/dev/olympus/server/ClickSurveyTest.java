package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ClickSurveyTest {
    /** The last strip of the cottage: seven wide, seven long, roof at five. */
    private static final Cell BACK = new Cell(3, 5, 6), FRONT = new Cell(3, 5, 0);

    @Test void looksFromTheSideTheCellIsOn() {
        assertEquals(new Cell(4, 0, 9), new ClickSurvey(7, 7).view(BACK, new Cell(3, 0, -4), 0));
        assertEquals(new Cell(4, 0, -3), new ClickSurvey(7, 7).view(FRONT, new Cell(3, 0, 12), 0));
    }

    @Test void nobodyGoesToTheSamePlaceTwiceInHalfAMinute() {
        var survey = new ClickSurvey(30, 30);
        var cell = new Cell(15, 5, 0);
        var here = new Cell(15, 0, 20);
        assertEquals(new Cell(16, 0, -3), survey.view(cell, here, 100));
        assertNull(survey.view(cell, here, 100 + ClickSurvey.AGAIN - 1));
        // The neighbour shares the place, a cell farther along the wall has its own.
        assertNull(survey.view(new Cell(16, 5, 0), here, 200));
        assertNotNull(survey.view(new Cell(23, 5, 0), here, 200));
        assertEquals(new Cell(16, 0, -3), survey.view(cell, here, 100 + ClickSurvey.AGAIN));
    }

    @Test void aPlaceNobodyWentToIsFreeAgain() {
        var survey = new ClickSurvey(30, 30);
        var cell = new Cell(15, 5, 0);
        var here = new Cell(15, 0, 20);
        var view = survey.view(cell, here, 100);
        assertNull(survey.view(cell, here, 101));
        survey.free(view);
        assertEquals(view, survey.view(cell, here, 102));
    }

    @Test void aCornerOffersBothItsSidesAndThenStops() {
        var survey = new ClickSurvey(30, 30);
        var corner = new Cell(0, 5, 0);
        var here = new Cell(-3, 0, 5);
        var seen = new HashSet<Cell>();
        for (Cell view; (view = survey.view(corner, here, 0)) != null; ) assertTrue(seen.add(view));
        assertEquals(Set.of(new Cell(0, 0, -3), new Cell(-3, 0, 0)), seen);
    }

    @Test void theMiddleOfALargePlanHasNoViewFromOutside() {
        assertNull(new ClickSurvey(30, 30).view(new Cell(15, 5, 15), new Cell(0, 0, 0), 0));
    }

    @Test void nothingSeenLeavesEveryColumnDark() {
        var dark = ClickSurvey.dark(BACK, -1, at -> false, at -> true);
        assertEquals(60, dark.size());
        assertTrue(dark.stream().allMatch(at -> at.y() == 6));
    }

    @Test void aColumnSeenDownToItsFootingIsNotDark() {
        // Known everywhere, with the ground at minus one.
        assertTrue(ClickSurvey.dark(BACK, -1, at -> true, at -> at.y() >= 0).isEmpty());
        // Behind the house only the air above the roof is known.
        var dark = ClickSurvey.dark(BACK, -1, at -> at.z() < 7 || at.y() >= 5, at -> at.y() >= 0);
        assertFalse(dark.isEmpty());
        assertTrue(dark.stream().allMatch(at -> at.z() >= 7 && at.y() == 4));
        // What lies under a known footing does not matter.
        assertTrue(ClickSurvey.dark(BACK, -1, at -> at.y() >= 3, at -> at.y() >= 4).isEmpty());
    }
}
