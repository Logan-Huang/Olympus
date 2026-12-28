package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.olympus.server.SiteIdle.Bar;
import dev.olympus.server.SiteIdle.End;
import java.util.List;
import org.junit.jupiter.api.Test;

class SiteIdleTest {
    private final SiteIdle idle = new SiteIdle();

    @Test
    void countsEachBuilderForTheCellNearestToWork() {
        idle.look();
        idle.cell("oak_planks", Bar.NEEDS);
        idle.cell("oak_planks", Bar.BELOW);
        idle.cell("oak_log", Bar.TAKEN);
        idle.hand(false, List.of("oak_planks"));
        idle.hand(false, List.of("oak_planks", "oak_log"));
        idle.hand(false, List.of("glass"));
        idle.hand(true, List.of("oak_log"));
        idle.searched(End.SHUT);
        idle.searched(End.SHUT);
        idle.searched(End.FOUND);
        assertEquals("looks=1 hands=[turn:1.0, nothing:1.0, taken:1.0, below:1.0] cells=[taken:1.0, below:1.0, needs:1.0] searches=[shut:2, found:1]", idle.line());
    }

    @Test
    void givesTheAverageOfALookAndBeginsAnew() {
        idle.look();
        idle.cell("glass", Bar.OPEN);
        idle.hand(false, List.of("glass"));
        idle.look();
        idle.hand(false, List.of("glass"));
        assertEquals("looks=2 hands=[nothing:0.5, open:0.5] cells=[open:0.5] searches=[]", idle.line());
        assertEquals("", idle.line());
    }

    @Test
    void tellsHowOftenThereWasAnotherPlaceBehindThePoorOnes() {
        idle.look();
        idle.searched(End.FOUND);
        idle.past(true);
        idle.searched(End.POOR);
        idle.past(false);
        idle.past(false);
        idle.spared();
        assertEquals("looks=1 hands=[] cells=[] searches=[poor:1, found:1] spared=1 behind_poor=1/3", idle.line());
        idle.look();
        assertEquals("looks=1 hands=[] cells=[] searches=[]", idle.line());
    }
}
