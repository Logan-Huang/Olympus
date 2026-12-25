package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

final class SiegeWatchTest {
    @Test void onlyTheNearestAreLookedAt() {
        var monsters = new ArrayList<>(IntStream.range(0, 300).boxed().toList());
        Collections.reverse(monsters);
        var looked = new ArrayList<Integer>();
        var seen = SiegeWatch.seen(monsters, m -> m, m -> {
            looked.add(m);
            return m % 5 == 0;
        });
        assertEquals(IntStream.range(0, SiegeWatch.MOST).boxed().toList(), looked);
        assertEquals(List.of(0, 5, 10, 15), seen);
    }

    /** Forty damaged buildings may all ask in the same tick. */
    @Test void oneLookASecondForAllRepairs() {
        var watch = new SiegeWatch();
        int looks = 0;
        for (int now = 1000; now < 1200; now++) for (int repair = 0; repair < 40; repair++) if (watch.due(now)) looks++;
        assertEquals(10, looks);
    }
}
