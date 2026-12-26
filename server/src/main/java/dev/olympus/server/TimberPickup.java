package dev.olympus.server;

import java.util.UUID;

/** One contact on one server player. No pickup history survives the attempt. */
public final class TimberPickup {
    public interface Holder {
        TimberPickup olympus$timberPickup();
        void olympus$timberPickup(TimberPickup attempt);
    }

    private final Holder player;
    private final UUID expected;
    private boolean received;

    private TimberPickup(Holder player, UUID expected) {
        this.player = player;
        this.expected = expected;
    }

    static TimberPickup begin(Holder player, UUID expected) {
        if (player.olympus$timberPickup() != null) return null;
        var attempt = new TimberPickup(player, expected);
        player.olympus$timberPickup(attempt);
        return attempt;
    }

    public void pickedUp(UUID item) {
        if (expected.equals(item)) received = true;
    }

    boolean confirmed(Holder picker, int contact, int gain, int picked) {
        return received && player == picker && player.olympus$timberPickup() == this
                && Salvage.timberReceipt(contact, gain, picked);
    }

    void stop() {
        if (player.olympus$timberPickup() == this) player.olympus$timberPickup(null);
    }
}
