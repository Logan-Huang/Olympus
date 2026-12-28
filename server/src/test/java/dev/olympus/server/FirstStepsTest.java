package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

final class FirstStepsTest {
    @Test void threeBeginInATickAndNobodyWaitsLongerThanEight() {
        var begins = IntStream.range(0, SchematicBuild.MAX_WORKERS).map(number -> (int) IntStream.iterate(0, tick -> tick + 1).takeWhile(tick -> FirstSteps.waits(number, tick)).count()).toArray();
        assertEquals(0, begins[0]);
        assertEquals(8, IntStream.of(begins).max().orElseThrow());
        for (int tick = 0; tick <= 8; tick++) {
            int now = tick;
            assertTrue(IntStream.of(begins).filter(at -> at == now).count() <= FirstSteps.AT_ONCE);
        }
    }

    @Test void whoComesLaterDoesNotWait() {
        for (int number = 0; number < 60; number++) assertEquals(false, FirstSteps.waits(number, 20));
    }
}
