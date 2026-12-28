package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PartLaidTest {
    /** One slab and a double one, three in the packs. At every moment the bill and the packs say the same. */
    @Test void aLaidHalfIsOffTheBill() {
        var part = new PartLaid();
        int bill = 3, packs = 3;
        packs--;
        bill -= part.stands(7, 1);
        assertEquals(packs, bill);
        // Looked at again, it is still the same half.
        bill -= part.stands(7, 1);
        assertEquals(packs, bill);
        packs--;
        bill -= 2 - part.over(7);
        assertEquals(packs, bill);
        assertEquals(1, bill);
    }

    /** Bill, packs and what hangs in between, before and after every step of a double slab. No step loses a piece or counts one twice. */
    @Test void whatHangsBetweenPackAndBillIsCountedOnce() {
        var part = new PartLaid();
        int bill = 2, packs = 2, standing = 0;
        assertEquals(bill, packs + part.loose(3, standing));
        for (int half = 1; half <= 2; half++) {
            // The click takes one out of the pack before anybody has written it down.
            packs--;
            standing++;
            assertEquals(bill, packs + part.loose(3, standing));
            if (half == 1) bill -= part.stands(3, standing);
            else bill -= 2 - part.over(3);
            if (half == 1) assertEquals(bill, packs + part.loose(3, standing));
        }
        assertEquals(0, bill);
        assertEquals(0, packs);
    }

    @Test void aHalfThatIsGoneIsDueAgain() {
        var part = new PartLaid();
        int bill = 4;
        bill -= part.stands(1, 3);
        assertEquals(1, bill);
        bill -= part.stands(1, 1);
        assertEquals(3, bill);
        bill -= part.stands(1, 0);
        assertEquals(4, bill);
        assertEquals(0, part.of(1));
        assertEquals(0, part.over(1));
    }
}
