package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EmptyHandsTest {
    @Test void nobodyWithEmptyHandsBringsAnythingBack() {
        assertEquals("coming home without sand · ", MaterialTrip.homebound(0, "sand"));
        assertEquals("bringing sand back · ", MaterialTrip.homebound(12, "sand"));
    }

    @Test void aWayHomeThatStopsSaysWhatWasMissedOrWhatIsStillCarried() {
        assertEquals("found no sand to the south, 120 blocks from home", MaterialTrip.stranded(true, "sand", "south", 120));
        assertEquals("return route blocked while carrying sand", MaterialTrip.stranded(false, "sand", "south", 120));
    }
}
