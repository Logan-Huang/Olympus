package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HouseSurveyTest {
    private static final Cell NEAR = new Cell(1, 0, 0), BESIDE = new Cell(2, 0, 0), FAR = new Cell(9, 0, 0), HERE = new Cell(0, 0, 0);

    private static HouseSurvey begun(List<Cell> dark) {
        var survey = new HouseSurvey();
        assertTrue(survey.found(100));
        assertFalse(survey.ends(100, () -> dark));
        return survey;
    }

    @Test void aNewHouseHasNone() {
        var survey = new HouseSurvey();
        assertFalse(survey.running(0));
        assertFalse(survey.begun());
        assertFalse(survey.ends(5000, () -> { throw new AssertionError("nobody counts"); }));
    }

    @Test void theFirstBlockThatStoodBeginsItAndNoLaterOne() {
        var survey = begun(List.of(NEAR));
        assertFalse(survey.found(400));
        assertTrue(survey.running(100 + HouseSurvey.TICKS - 1));
        assertFalse(survey.running(100 + HouseSurvey.TICKS), "a minute at most, whatever is still dark");
        assertTrue(survey.ends(100 + HouseSurvey.TICKS, () -> List.of(NEAR)));
        assertFalse(survey.ends(100 + HouseSurvey.TICKS + 20, () -> List.of(NEAR)), "told once");
        assertEquals(List.of(NEAR), survey.dark(), "these count as missing");
    }

    @Test void itEndsAsSoonAsEverythingIsSeen() {
        var survey = begun(List.of(NEAR));
        assertFalse(survey.ends(110, () -> { throw new AssertionError("counted once a second"); }));
        assertTrue(survey.ends(120, List::of));
        assertFalse(survey.running(120));
        assertFalse(survey.found(130), "nor does it begin again");
    }

    @Test void whatShowsFromNowhereDoesNotHoldItUp() {
        var survey = begun(List.of(NEAR, FAR));
        survey.vain(NEAR);
        assertFalse(survey.ends(120, () -> List.of(NEAR, FAR)));
        survey.vain(FAR);
        assertTrue(survey.ends(140, () -> List.of(NEAR, FAR)));
    }

    @Test void twoLookAtDifferentEnds() {
        var survey = begun(List.of(BESIDE, FAR, NEAR));
        assertEquals(NEAR, survey.next(HERE, Set.of(), cell -> false));
        assertEquals(BESIDE, survey.next(HERE, Set.of(), NEAR::equals), "seen since the last count. Whoever found nothing to look at went for wood");
        assertEquals(FAR, survey.next(HERE, Set.of(NEAR), cell -> false));
        assertEquals(BESIDE, survey.next(HERE, Set.of(NEAR, FAR), cell -> false), "close to another one is better than idle");
        survey.vain(BESIDE);
        assertNull(survey.next(HERE, Set.of(NEAR, FAR), cell -> false));
    }

    @Test void twoOrThreeGoAndOneAloneGoesAsWell() {
        assertEquals(1, HouseSurvey.eyes(1));
        assertEquals(2, HouseSurvey.eyes(3));
        assertEquals(3, HouseSurvey.eyes(6));
        assertEquals(3, HouseSurvey.eyes(20));
    }
}
