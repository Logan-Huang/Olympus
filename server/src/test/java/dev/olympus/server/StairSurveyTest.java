package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StairSurveyTest {
    private static final Cell START = new Cell(2, 16, 1), ROW = new Cell(2, 0, 40);
    private static final Cell EDGE = new Cell(2, 16, 18), LIP = new Cell(2, 16, 19), DOWN = new Cell(2, 15, 19);

    private static final class Grade implements SchematicRoute.Ground {
        Cell unknown, unsafe;
        int extraDrop;

        private int surface(Cell pos) {
            return Math.clamp(34 - pos.z(), 0, 16) - (pos.z() == LIP.z() ? extraDrop : 0);
        }

        @Override public boolean known(Cell pos) { return !pos.equals(unknown); }
        @Override public boolean clear(Cell pos) {
            assertTrue(known(pos));
            return pos.y() >= surface(pos) && !pos.equals(unsafe);
        }
        @Override public boolean floor(Cell pos) {
            var below = pos.offset(0, -1, 0);
            assertTrue(known(below));
            return pos.y() == surface(pos) && !below.equals(unsafe);
        }
        @Override public double stand(Cell pos) {
            return floor(pos) && clear(pos) && clear(pos.offset(0, 1, 0)) ? pos.y() : Double.NaN;
        }
    }

    @Test void oneGroundedStepCloserAtATimeOverTheGrade() {
        var grade = new Grade();
        var here = START;
        for (int i = 0; i < 33; i++) {
            var path = StairSurvey.step(grade, here, StairSurvey.toward(here, ROW));
            assertEquals(2, path.size());
            assertEquals(here, path.getFirst().feet());
            assertTrue(SchematicRoute.intact(grade, path.getFirst(), path.getLast()));
            here = path.getLast().feet();
            assertEquals(START.z() + i + 1, here.z());
        }
        assertEquals(new Cell(2, 0, 34), here);
        assertNull(StairSurvey.toward(here, ROW));
        assertNull(StairSurvey.toward(EDGE, EDGE.offset(0, -5, 0)));
        assertEquals(EDGE.offset(-1, 0, 0), StairSurvey.toward(EDGE, EDGE.offset(-6, -2, 1)));
    }

    @Test void noUnknownOrUnsafeSupportBodyOrOverheadEvenAfterPlanning() {
        for (var pos : new Cell[]{EDGE.offset(0, -1, 0), EDGE, EDGE.offset(0, 1, 0),
                DOWN.offset(0, -1, 0), DOWN, LIP, LIP.offset(0, 1, 0)}) {
            var grade = new Grade();
            assertTrue(StairSurvey.intact(grade, EDGE, DOWN));
            grade.unknown = pos;
            assertTrue(StairSurvey.step(grade, EDGE, LIP).isEmpty());
            grade.unknown = null;
            grade.unsafe = pos;
            assertFalse(StairSurvey.intact(grade, EDGE, DOWN));
            assertTrue(StairSurvey.step(grade, EDGE, LIP).isEmpty());
        }
    }

    @Test void noJumpShortcutOrTwoBlockDrop() {
        var grade = new Grade();
        grade.extraDrop = 1;
        assertTrue(StairSurvey.step(grade, EDGE, LIP).isEmpty());
        assertFalse(StairSurvey.intact(grade, EDGE, DOWN.offset(0, -1, 0)));
        assertFalse(StairSurvey.intact(grade, START, START.offset(1, 0, 1)));
        assertFalse(StairSurvey.intact(grade, START, START.offset(0, 0, 2)));
        grade.extraDrop = 0;
        assertFalse(StairSurvey.intact(grade, DOWN, EDGE));
    }

    @Test void sealedApproachBacksOffUntilANewObservationAllowsProgress() {
        var grade = new Grade();
        grade.unsafe = LIP;
        var survey = new StairSurvey();
        int calls = 0;
        for (int now = 0; now < 500; now++) if (survey.begin(EDGE, now)) {
            calls++;
            assertTrue(StairSurvey.step(grade, EDGE, LIP).isEmpty());
        }
        assertEquals(3, calls);
        grade.unsafe = null;
        assertTrue(survey.begin(EDGE, 500));
        assertEquals(DOWN, StairSurvey.step(grade, EDGE, LIP).getLast().feet());
        assertTrue(survey.begin(DOWN, 520));
        assertFalse(survey.begin(DOWN, 521));
    }
}
