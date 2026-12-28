package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OpenBillTest {
    private static final Map<String, Integer> LEFT = Map.of("oak_planks", 40, "stone_bricks", 30, "glass", 2);

    private static OpenBill look(List<Integer> asked) {
        var look = new OpenBill(t -> {
            asked.add(t);
            return t % 2 == 0;
        });
        for (int t = 0; t < 40; t++) look.due(t, "oak_planks", 1, true);
        for (int t = 40; t < 70; t++) look.due(t, "stone_bricks", 1, t < 60);
        look.stands("glass", 2);
        look.stands("stone_bricks", 4);
        return look.whole(100, new BitSet(), LEFT);
    }

    @Test void everybodyInTheTickHasTheSameLookAndTheWorldIsAskedOnce() {
        var asked = new ArrayList<Integer>();
        var look = look(asked);
        assertEquals(Map.of("oak_planks", 40, "stone_bricks", 30), look.soon());
        assertEquals(Map.of("oak_planks", 40, "stone_bricks", 26), look.all());
        var next = look.next(Map.of());
        assertEquals(Map.of("oak_planks", 20, "stone_bricks", 10), next);
        int once = asked.size();
        assertEquals(60, once);
        // Another one with other pieces at the site gets a bill of its own out of the same answers.
        assertEquals(next, look.next(Map.of("oak_planks", 30)));
        assertEquals(once, asked.size());
    }

    @Test void theBillIsTheOneOfNextBlocks() {
        var here = Map.of("oak_planks", 3, "stone_bricks", 1);
        var plain = new NextBlocks(here, t -> t % 2 == 0);
        for (int t = 0; t < 60; t++) plain.offer(t, t < 40 ? "oak_planks" : "stone_bricks", 1);
        assertEquals(plain.bill(), look(new ArrayList<>()).next(here));
    }

    @Test void aLaidBlockOrThePartOfOneEndsIt() {
        var look = look(new ArrayList<>());
        var done = new BitSet();
        assertTrue(look.holds(100, done, LEFT));
        assertFalse(look.holds(101, done, LEFT));
        done.set(3);
        assertFalse(look.holds(100, done, LEFT));
        assertFalse(look.holds(100, new BitSet(), Map.of("oak_planks", 39, "stone_bricks", 30, "glass", 2)));
    }

    /** One caller strikes the last kinds off its bill. The next one still has them. */
    @Test void nobodyChangesTheLookOfTheOthers() {
        var look = look(new ArrayList<>());
        look.soon().clear();
        look.all().clear();
        look.next(Map.of()).clear();
        assertEquals(Map.of("oak_planks", 40, "stone_bricks", 30), look.soon());
        assertEquals(Map.of("oak_planks", 40, "stone_bricks", 26), look.all());
        assertEquals(Map.of("oak_planks", 20, "stone_bricks", 10), look.next(Map.of()));
    }

    @Test void aLookThatIsNotOverCountsForNobody() {
        assertFalse(new OpenBill(t -> true).holds(0, new BitSet(), Map.of()));
    }
}
