package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

class HillCoverTest {
    private final HillCover cover = new HillCover();
    private final TreeSet<Integer> column = new TreeSet<>(java.util.List.of(2, 3, 5));
    private int looks;

    private int top() {
        return cover.top(0, column::contains, () -> {
            looks++;
            return column.isEmpty() ? -1 : column.last();
        });
    }

    @Test void theFloorIsFreeInTheTickInWhichTheLastBlockOverItGoes() {
        assertTrue(cover.due(100));
        cover.count(new int[] {5, -1}, 3, 100);
        assertFalse(cover.due(101));
        assertEquals(5, top());
        column.remove(5);
        assertEquals(3, top(), "nobody waits for the next count");
        column.remove(2);
        assertEquals(3, top());
        assertEquals(1, looks, "one look for each block that went from the top");
        column.remove(3);
        assertEquals(-1, top());
        assertEquals(-1, top());
        assertEquals(2, looks);
        assertEquals(-1, cover.top(1, y -> false, () -> fail("nothing lies there")));
    }

    @Test void theCrewHasDugNothingSinceTheGroundLastChanged() {
        cover.count(new int[] {5}, 3, 100);
        assertEquals(0, cover.idle(100));
        cover.count(new int[] {5}, 3, 120);
        assertEquals(20, cover.idle(120));
        cover.count(new int[] {5}, 4, 140);
        assertEquals(0, cover.idle(140), "more came to light under what was dug");
        cover.count(new int[] {5}, 4, 540);
        assertEquals(400, cover.idle(540));
    }
}
