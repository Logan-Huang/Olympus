package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PromptTest {
    @Test void nobodyIsLookedAfterWithoutAClimb() { assertFalse(new HoleWatch.Prompt().asked(0)); }

    /** Below the sand of a beach somebody stood for 544 ticks after the climb had ended. */
    @Test void oneLookRightAfterTheClimb() {
        var prompt = new HoleWatch.Prompt();
        prompt.ask(500);
        assertTrue(prompt.asked(500));
        assertTrue(prompt.asked(520), "the calm after the job that had the controls");
        prompt.looked();
        assertFalse(prompt.asked(521), "one look, and then the watch goes on as for everybody");
    }

    @Test void itIsForgottenAfterAWhile() {
        var prompt = new HoleWatch.Prompt();
        prompt.ask(500);
        assertFalse(prompt.asked(701));
        assertFalse(prompt.asked(20), "the clock of another world");
    }
}
