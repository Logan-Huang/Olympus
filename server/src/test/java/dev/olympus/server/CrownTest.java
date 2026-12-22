package dev.olympus.server;

import dev.olympus.server.Crown.Cell;
import dev.olympus.server.Crown.Sighting;
import dev.olympus.server.Crown.Verdict;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CrownTest {
    private final Map<Cell, Sighting> scene = new HashMap<>();
    private int looks;

    private void put(Sighting what, int... xyz) {
        for (int i = 0; i < xyz.length; i += 3) scene.put(new Cell(xyz[i], xyz[i + 1], xyz[i + 2]), what);
    }

    /** Level ground below y=0 and open air above it. */
    private Crown.Finding study(int x, int y, int z) {
        looks = 0;
        return Crown.study(new Cell(x, y, z), 420, pos -> {
            looks++;
            return scene.getOrDefault(pos, pos.y() < 0 ? Sighting.GROUND : Sighting.OPEN);
        });
    }

    private void acacia() {
        put(Sighting.LOG, 0, 0, 0, 0, 1, 0, 0, 2, 0, 0, 3, 0, 0, 4, -1, 0, 5, -1, 1, 5, 0, 2, 6, 0);
        put(Sighting.LEAF, 0, 6, -1, 1, 6, -1, -1, 6, -1, 0, 6, -2, 2, 7, 0, 3, 6, 0);
    }

    @Test void aStandingTreeIsLeftAlone() {
        acacia();
        assertEquals(Verdict.STANDING, study(0, 5, -1).verdict());
        assertEquals(Verdict.STANDING, study(2, 6, 0).verdict());
        assertEquals(Verdict.STANDING, study(0, 2, 0).verdict());
        assertTrue(looks < 10);
    }

    @Test void theCrownOfAFelledTrunkHangs() {
        acacia();
        for (int y = 0; y < 4; y++) scene.remove(new Cell(0, y, 0));
        var crown = study(2, 6, 0);
        assertEquals(Verdict.HANGING, crown.verdict());
        assertEquals(new Cell(0, 0, -1), crown.foot());
        assertEquals(Set.of(new Cell(0, 4, -1), new Cell(0, 5, -1), new Cell(1, 5, 0), new Cell(2, 6, 0)),
                Set.copyOf(crown.logs()));
        assertEquals(4, crown.gap().size());
        assertTrue(looks <= 420);
    }

    @Test void nobodyTouchesWhatAPlayerBuilt() {
        acacia();
        for (int y = 0; y < 4; y++) scene.remove(new Cell(0, y, 0));
        put(Sighting.MADE, 3, 7, 1);
        assertEquals(Verdict.MADE, study(0, 5, -1).verdict());
        // A log on a wire, without a crown of its own.
        scene.clear();
        put(Sighting.LOG, 0, 5, 0);
        assertEquals(Verdict.UNSURE, study(0, 5, 0).verdict());
        // Hanging over somebody's roof.
        put(Sighting.LEAF, 0, 6, 0, 1, 5, 0, -1, 5, 0);
        assertEquals(Verdict.HANGING, study(0, 5, 0).verdict());
        put(Sighting.MADE, 0, 2, 0);
        assertEquals(Verdict.UNSURE, study(0, 5, 0).verdict());
    }

    @Test void aHiddenTrunkIsNotAGap() {
        acacia();
        for (int y = 0; y < 60; y++) scene.put(new Cell(0, 3 - y, 0), Sighting.HIDDEN);
        assertEquals(Verdict.UNSURE, study(0, 5, -1).verdict());
        // The foot shows below whatever stands in front of the rest.
        scene.clear();
        acacia();
        put(Sighting.HIDDEN, 0, 3, 0, 0, 2, 0);
        assertEquals(Verdict.STANDING, study(0, 5, -1).verdict());
    }

    @Test void aCrownOverHiddenGroundOnlyAsksForACloserLook() {
        acacia();
        for (int y = 0; y < 4; y++) scene.remove(new Cell(0, y, 0));
        for (int y = 0; y > -30; y--) scene.put(new Cell(0, y, -1), Sighting.HIDDEN);
        var crown = study(0, 5, -1);
        assertEquals(Verdict.DOUBTFUL, crown.verdict());
        assertEquals(new Cell(0, 1, -1), crown.foot());
        assertEquals(3, crown.gap().size());
        // Two clear cells could be a branch over a slope.
        put(Sighting.HIDDEN, 0, 1, -1);
        assertEquals(Verdict.UNSURE, study(0, 5, -1).verdict());
    }

    @Test void looksAreBounded() {
        looks = 0;
        assertEquals(Verdict.UNSURE, Crown.study(new Cell(0, 90, 0), 300, pos -> {
            looks++;
            return Sighting.LOG;
        }).verdict());
        assertTrue(looks <= 300);
    }
}
