package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * How many gifts a crew has asked for, and how many of them came to anything. At the lodge of the 25th none of sixteen did, and nobody
 * saw it before the single lines were read. Keeps only those that are still open, no more than one for each worker. Unit tested.
 */
final class GiftTally {
    private final List<Supplier<Boolean>> open = new ArrayList<>();
    private int asked, given, failed;

    /** @param result null as long as the gift is on its way */
    void asked(Supplier<Boolean> result) {
        settle();
        asked++;
        open.add(result);
    }

    private void settle() {
        open.removeIf(gift -> {
            var result = gift.get();
            if (result == null) return false;
            if (result) given++;
            else failed++;
            return true;
        });
    }

    @Override public String toString() {
        settle();
        return "gifts=" + asked + " given=" + given + " failed=" + failed;
    }
}
