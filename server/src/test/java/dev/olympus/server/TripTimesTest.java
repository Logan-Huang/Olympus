package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TripTimesTest {
    @Test void oneLineForATrip() {
        var times = new TripTimes();
        for (int i = 0; i < 3; i++) times.out(i == 0 ? TripTimes.Lead.REPORT : TripTimes.Lead.SCOUTING);
        times.add(TripTimes.Phase.BACK);
        assertEquals("out=3 look=0 cut=0 pickup=0 other=0 back=1 scouting=2 report=1 seen=0", times.toString());
    }
}
