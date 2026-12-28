package dev.olympus.server;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortableTablesTest {
    private final UUID atlas = new UUID(0, 1), iris = new UUID(0, 2);
    private final SharedStations.Station table = new SharedStations.Station("overworld", false, 3, 64, 5);

    @Test void aTableSetDownForOneJobIsNoneForTheOthers() {
        var tables = new PortableTables();
        assertFalse(tables.closed(table, iris), "nobody has said anything about this one");
        tables.placed(table, atlas);
        assertTrue(tables.closed(table, iris));
        assertFalse(tables.closed(table, atlas), "its owner works there");
        assertFalse(tables.closed(new SharedStations.Station("overworld", false, 3, 64, 6), iris), "the one beside it is another");
    }

    @Test void whatItsJobLeavesStandingIsForEverybody() {
        var tables = new PortableTables();
        tables.placed(table, atlas);
        tables.over(table, atlas);
        assertFalse(tables.closed(table, iris));
        tables.placed(table, iris);
        assertTrue(tables.closed(table, atlas), "the next one there has set it down");
        tables.over(table, atlas);
        assertTrue(tables.closed(table, atlas), "the end of an earlier job says nothing about it");
        tables.clear();
        assertFalse(tables.closed(table, atlas), "another world");
    }
}
