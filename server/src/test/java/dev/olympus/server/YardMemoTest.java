package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.*;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import org.junit.jupiter.api.Test;

class YardMemoTest {
    private int reads;
    private boolean solid;
    private final Ground ground = new Ground() {
        @Override public double stand(Cell feet) { reads++; return solid ? Double.NaN : feet.y() + 0.5; }
        @Override public boolean clear(Cell cell) { reads++; return !solid; }
    };
    private final YardMemo memo = new YardMemo(new Cell(-3, 60, -3), new Cell(6, 70, 6));

    @Test void aCellIsReadOnceForAllWhoAsk() {
        var yard = memo.at(100).over(ground);
        var cell = new Cell(-3, 60, 6);
        for (int i = 0; i < 5; i++) {
            assertEquals(60.5, yard.stand(cell));
            assertTrue(yard.clear(cell));
        }
        assertEquals(2, reads);
        assertTrue(memo.at(120).over(ground).clear(cell));
        assertEquals(2, reads);
    }

    /** One builder stood on a doorstep for good: the search did not know of the bed below it, and every step over it was refused. */
    @Test void aPlantedBedIsOneInTheMemoryAsWell() {
        var bed = new Cell(1, 60, 1);
        var field = new Ground() {
            @Override public double stand(Cell feet) { return feet.y(); }
            @Override public boolean clear(Cell cell) { return true; }
            @Override public boolean planted(Cell soil) { return soil.equals(bed); }
        };
        var before = new Cell(-1, 62, 1);
        var landing = new Cell(0, 60, 1);
        var free = new Cell(5, 60, 5);
        for (var view : new Ground[]{field, memo.at(100).over(field), SitePocket.with(field, free), SitePocket.without(field, free), SiteSteps.built(field, cell -> null)}) {
            assertFalse(SchematicRoute.canStep(view, before, 62, landing, 60));
            assertTrue(SchematicRoute.canStep(view, before, 62, new Cell(0, 60, 3), 60));
        }
    }

    @Test void aNoIsRememberedAsWell() {
        solid = true;
        var yard = memo.at(100).over(ground);
        for (int i = 0; i < 3; i++) {
            assertTrue(Double.isNaN(yard.stand(new Cell(0, 64, 0))));
            assertFalse(yard.clear(new Cell(0, 64, 0)));
        }
        assertEquals(2, reads);
    }

    @Test void aChangeCountsAtOnceForTheCellsRoundIt() {
        var yard = memo.at(100).over(ground);
        assertTrue(yard.clear(new Cell(2, 64, 2)));
        assertTrue(yard.clear(new Cell(2, 65, 2)));
        assertTrue(yard.clear(new Cell(3, 64, 2)));
        solid = true;
        memo.changed(2, 64, 2);
        assertFalse(yard.clear(new Cell(2, 64, 2)));
        assertFalse(yard.clear(new Cell(2, 65, 2)));
        // Nobody has told of the neighbor. It is read again when its time is over.
        assertTrue(yard.clear(new Cell(3, 64, 2)));
        assertFalse(memo.at(100 + YardMemo.AGE).over(ground).clear(new Cell(3, 64, 2)));
    }

    @Test void theQuestionsDoNotMix() {
        memo.at(5);
        assertTrue(memo.ask(YardMemo.SOLID, 1, 61, 1, (x, y, z) -> true));
        assertFalse(memo.ask(YardMemo.ROOM, 1, 61, 1, (x, y, z) -> false));
        assertFalse(memo.ask(YardMemo.KNOWN, 1, 61, 1, (x, y, z) -> false));
        assertTrue(memo.ask(YardMemo.SOLID, 1, 61, 1, (x, y, z) -> false));
        assertFalse(memo.ask(YardMemo.ROOM, 1, 61, 1, (x, y, z) -> true));
    }

    @Test void severalQuestionsOfOneMomentReadACellOnceAndTheNextOnesReadItAnew() {
        var cell = new Cell(0, 64, 0);
        for (int moment = 1; moment < 4; moment++) {
            var now = memo.anew().over(ground);
            for (int i = 0; i < 3; i++) now.stand(cell);
            assertEquals(moment, reads);
        }
    }

    /** Both look in the same tick. The shared picture ends with the look of the first one, so the block that is laid between them counts for the second. */
    @Test void aBlockLaidBetweenTwoLooksOfOneTickIsInTheWayOfTheSecond() {
        var laid = new java.util.HashSet<Cell>();
        var site = new Ground() {
            @Override public double stand(Cell feet) { return feet.y() == 64 && !laid.contains(feet) ? 64 : Double.NaN; }
            @Override public boolean clear(Cell cell) { return cell.y() >= 64 && !laid.contains(cell); }
        };
        Cell from = new Cell(0, 64, 0), to = new Cell(4, 64, 0), min = new Cell(-1, 63, 0), max = new Cell(5, 68, 0);
        // A passage one block wide.
        assertEquals(5, SchematicRoute.find(memo.anew().over(site), from, to, min, max, 100).size());
        laid.add(new Cell(2, 64, 0));
        laid.add(new Cell(2, 65, 0));
        assertEquals(java.util.List.of(), SchematicRoute.find(memo.anew().over(site), from, to, min, max, 100));
        laid.clear();
        assertEquals(5, SchematicRoute.find(memo.anew().over(site), from, to, min, max, 100).size());
    }

    @Test void outsideTheYardNothingIsKept() {
        var yard = memo.at(100).over(ground);
        yard.clear(new Cell(7, 64, 0));
        yard.clear(new Cell(7, 64, 0));
        yard.stand(new Cell(0, 59, 0));
        yard.stand(new Cell(0, 59, 0));
        assertEquals(4, reads);
        memo.changed(200, 64, 0);
    }

    @Test void anotherServerCountsFromTheStart() {
        assertTrue(memo.at(90000).over(ground).clear(new Cell(0, 64, 0)));
        solid = true;
        assertFalse(memo.at(10).over(ground).clear(new Cell(0, 64, 0)));
    }
}
