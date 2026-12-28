package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TripTimesTest {
    @Test void oneLineForATrip() {
        var times = new TripTimes();
        for (int i = 0; i < 3; i++) times.out(i == 0 ? TripTimes.Lead.REPORT : TripTimes.Lead.SCOUTING);
        times.add(TripTimes.Phase.BACK);
        times.add(TripTimes.Phase.CUT);
        times.cut(TripTimes.Part.LEAVES);
        times.log(0);
        times.log(4);
        times.stood(TripTimes.Phase.OUT);
        times.stood(TripTimes.Part.STEP);
        times.stood(TripTimes.Part.SWING);
        times.at(30.9);
        times.at(12);
        assertEquals("out=3 look=0 cut=1 pickup=0 other=0 back=1 scouting=2 report=1 seen=0 swing=0 leaves=1 climb=0 down=0 plant=0 step=0 stood=1/1/0 far=30 by=1/0/1", times.toString());
    }
}
