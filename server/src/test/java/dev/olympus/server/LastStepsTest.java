package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class LastStepsTest {
    @Test void oneThatFailsDoesNotKeepTheOthersFromBeingWritten() {
        var done = new ArrayList<String>();
        LastSteps.run(() -> done.add("receipts"), () -> { throw new IllegalArgumentException("Invalid chest"); }, () -> done.add("damage"));
        assertEquals(List.of("receipts", "damage"), done);
    }
}
