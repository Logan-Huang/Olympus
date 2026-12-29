package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TimberPickupTest {
    private static final UUID A = new UUID(1, 1), B = new UUID(1, 2);
    private static final class Picker implements TimberPickup.Holder {
        private TimberPickup contact;
        public TimberPickup olympus$timberPickup() { return contact; }
        public void olympus$timberPickup(TimberPickup attempt) { contact = attempt; }
    }

    @Test void sameTickSevenOfTheSameSpeciesFromAnotherStackCannotRetireTheReport() {
        var player = new Picker();
        var attempt = TimberPickup.begin(player, A);
        assertFalse(attempt.confirmed(player, 7, 7, 7));
        player.contact.pickedUp(B);
        assertFalse(attempt.confirmed(player, 7, 7, 7));
    }

    @Test void actualEntityStillNeedsTheOriginalPickerAndBothFullDeltas() {
        var player = new Picker();
        var attempt = TimberPickup.begin(player, A);
        player.contact.pickedUp(A);
        player.contact.pickedUp(B);
        assertFalse(attempt.confirmed(new Picker(), 7, 7, 7));
        assertFalse(attempt.confirmed(player, 7, 7, 0));
        assertFalse(attempt.confirmed(player, 7, 0, 7));
        assertFalse(attempt.confirmed(player, 7, 4, 4));
        assertTrue(attempt.confirmed(player, 7, 7, 7));
    }

    @Test void interruptedAttemptsCannotCarryOverOrReleaseAReplacement() {
        var player = new Picker();
        var old = TimberPickup.begin(player, A);
        assertNull(TimberPickup.begin(player, B));
        player.contact.pickedUp(A);
        old.stop();
        assertNull(player.contact);
        assertFalse(old.confirmed(player, 7, 7, 7));
        var next = TimberPickup.begin(player, A);
        old.stop();
        assertSame(next, player.contact);
        assertFalse(next.confirmed(player, 7, 7, 7));
        next.stop();
        assertNull(player.contact);
    }
}
