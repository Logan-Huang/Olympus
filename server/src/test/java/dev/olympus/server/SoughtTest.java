package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SoughtTest {
    private final Sought sought = new Sought();

    @Test void whatNobodyFindsForAMinuteTakesOneHead() {
        sought.out("sand", false, 100);
        sought.out("sand", false, 700);
        assertEquals(Map.of(), sought.most(Set.of("sand"), 1299));
        assertEquals(Map.of("sand", 1), sought.most(Set.of("sand"), 1300));
        // One has some, and the others may go there again.
        sought.out("sand", true, 1400);
        assertEquals(Map.of(), sought.most(Set.of("sand"), 1400));
    }

    @Test void whatWasNotFoundStaysSoUntilSomebodyHasSome() {
        sought.out("sand", false, 0);
        assertEquals(Map.of("sand", 1), sought.most(Set.of(), 1200), "also when the last one has come home");
        assertEquals(Map.of("sand", 1), sought.most(Set.of("sand"), 6000));
    }

    @Test void aShortLookAroundIsForgotten() {
        sought.out("sand", false, 0);
        assertEquals(Map.of(), sought.most(Set.of(), 600));
        sought.out("sand", false, 5000);
        assertEquals(Map.of(), sought.most(Set.of("sand"), 5600));
    }
}
