package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OwnStepsTest {
    @Test
    void theWayBackLeavesOutEveryDeadEnd() {
        var steps = new OwnSteps<String>();
        for (var cell : List.of("mouth", "a", "b", "b", "dead", "end", "dead", "b", "c", "d")) steps.mark(cell);
        assertEquals(List.of("d", "c", "b", "a", "mouth"), steps.back());
    }

    @Test
    void walkingBackShortensItAsItGoes() {
        var steps = new OwnSteps<Integer>();
        for (int i = 0; i < 600; i++) steps.mark(i);
        for (int i = 599; i >= 500; i--) steps.mark(i);
        assertEquals(501, steps.size());
        assertEquals(500, steps.back().getFirst());
        assertEquals(0, steps.back().getLast(), "a long tunnel never loses its mouth");
    }
}
