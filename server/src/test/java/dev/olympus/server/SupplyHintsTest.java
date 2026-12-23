package dev.olympus.server;

import dev.olympus.server.FieldNotes.Point;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SupplyHintsTest {
    private final SupplyHints hints = new SupplyHints();
    private final Point worker = new Point(0, 70, 0);
    private final Point frame = new Point(38, 72, 0);
    private final Point debris = new Point(36, 69, 2);

    @Test void requiresAdjacentRecentEvidenceInEitherOrder() {
        hints.report(SupplyHints.Cue.FRAME, frame, 0);
        hints.report(SupplyHints.Cue.NETHERRACK, worker, 0);
        assertNull(hints.nearest(worker, 0, 72, p -> true));
        hints.report(SupplyHints.Cue.NETHERRACK, debris, 601);
        assertNull(hints.nearest(worker, 601, 72, p -> true));
        hints.report(SupplyHints.Cue.FRAME, frame, 602);
        assertNull(hints.nearest(worker, 602, 24, p -> true));
        assertNull(hints.nearest(worker, 602, 72, p -> false));
        assertEquals(debris, hints.nearest(worker, 602, 72, p -> true).at());
        assertNull(hints.nearest(worker, 1803, 72, p -> true));
    }

    @Test void oneWorkerPerRuinWithoutSuppressingVillageSearches() {
        hints.report(SupplyHints.Cue.FRAME, frame, 0);
        hints.report(SupplyHints.Cue.NETHERRACK, debris, 1);
        var ruin = hints.nearest(worker, 2, 72, p -> true);
        assertFalse(ruin.village());
        hints.sent(ruin, 2);
        hints.report(SupplyHints.Cue.NETHERRACK, new Point(39, 69, 1), 10);
        assertNull(hints.nearest(worker, 11, 72, p -> true));
        hints.report(SupplyHints.Cue.BELL, frame, 12);
        assertTrue(hints.nearest(worker, 12, 72, p -> true).village());
        hints.finished(ruin, 40, true);
        hints.report(SupplyHints.Cue.FRAME, frame, 5000);
        hints.report(SupplyHints.Cue.NETHERRACK, debris, 5000);
        assertNull(hints.nearest(worker, 5001, 72, p -> true));
        hints.report(SupplyHints.Cue.FRAME, frame, 12041);
        hints.report(SupplyHints.Cue.NETHERRACK, debris, 12041);
        assertNotNull(hints.nearest(worker, 12042, 72, p -> true));
    }
}
