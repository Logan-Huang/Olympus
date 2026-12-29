package dev.olympus.server;

import dev.olympus.server.MaterialTrip.Turn;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MaterialTripTurnTest {
    private static final BlockPos HOME = new BlockPos(189, -45, 223);
    private static final BlockPos RIDGE = new BlockPos(189, -45, 207);
    private static final BlockPos SLOPE = new BlockPos(195, -50, 201);
    private static final BlockPos BANK = new BlockPos(200, -51, 200);

    private static SchematicBuild yard() {
        ClickBench.start();
        var model = new SchematicFile.Model("schem", 1, 2, 1, List.of("minecraft:air", "minecraft:spruce_log"),
                new short[]{0, 1}, 1, 0, 0, 0, 1).withSections(null, 1);
        var plan = SchematicPlan.analyze("Studio-Site-shore.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, HOME.below(2), List.of(new Agent("Iris", "Iris")), null, null, List.of(), null);
    }

    @ParameterizedTest @ValueSource(ints = {0, 4})
    void yieldingAtTheBankDoesNotSpendTheSecondMissTwice(int load) {
        var site = yard();
        var attempt = new MaterialTrip.HomeAttempt();
        var trail = new ArrayList<>(List.of(HOME, RIDGE, SLOPE));
        assertEquals(SLOPE, attempt.goal(trail, BANK, site, load, 1, true));
        assertEquals(RIDGE, attempt.goal(trail, BANK, site, load, 2, true));
        // The escape found no step. BACK replans at the same feet with the same miss count.
        assertEquals(RIDGE, attempt.goal(trail, BANK, site, load, 2, true));
        assertEquals(List.of(HOME, RIDGE), trail);
        if (load > 0) assertEquals(HOME, attempt.goal(trail, BANK, site, load, 3, true));
    }

    @Test void aRealLandingStillRejoinsAndLaterMissesCanSkipAgain() {
        var site = yard();
        var attempt = new MaterialTrip.HomeAttempt();
        var landing = RIDGE.north(16);
        var crest = landing.north(16);
        var trail = new ArrayList<>(List.of(HOME, RIDGE, landing, crest, crest.north(16)));
        assertEquals(crest, attempt.goal(trail, crest.north(32), site, 4, 2, true));
        assertEquals(RIDGE, attempt.goal(trail, landing, site, 4, 2, true));
        assertEquals(List.of(HOME, RIDGE), trail);
        assertEquals(RIDGE, attempt.goal(trail, landing, site, 4, 0, true));
        assertEquals(RIDGE, attempt.goal(trail, landing, site, 4, 1, true));
        assertEquals(HOME, attempt.goal(trail, landing, site, 4, 2, true));
        assertEquals(List.of(HOME), trail);
    }

    @Test void reportTheFirstCheckpointTriggerEvenWhenMoreThanOneApplies() {
        assertEquals(Turn.RECALL, Turn.checkpoint(true, true, true, true, 8));
        assertEquals(Turn.SEARCH_TIMEOUT, Turn.checkpoint(false, true, false, false, 20));
        assertEquals(Turn.SUCCESS, Turn.checkpoint(false, false, true, true, 8));
        assertEquals(Turn.HUNGER, Turn.checkpoint(false, false, false, true, 10));
        assertEquals(Turn.HEALTH, Turn.checkpoint(false, false, false, false, 10));
        assertNull(Turn.checkpoint(false, false, false, false, 11));
    }

    @Test void aFullPackAndRepeatedFailuresAreDistinctFromTimeAndDistanceLimits() {
        assertEquals(Turn.FULL_PACK, Turn.limit(-1, 16, true, true, true));
        assertEquals(Turn.FAILURES, Turn.limit(0, 16, false, false, false));
        assertEquals(Turn.CUT_LIMIT, Turn.limit(0, 15, true, false, false));
        assertEquals(Turn.TIMEOUT, Turn.limit(0, 15, false, true, true));
        assertEquals(Turn.RANGE, Turn.limit(0, 15, false, false, true));
        assertNull(Turn.limit(0, 15, false, false, false));
    }

    @Test void separateAPartialLoadFromAStalledRouteAndFailureToLeaveTheSite() {
        assertEquals(Turn.PARTIAL, Turn.noTarget(1, 6, true));
        assertEquals(Turn.BLOCKED_ROUTE, Turn.noTarget(0, 6, false));
        assertEquals(Turn.BLOCKED_EXIT, Turn.noTarget(0, 5, true));
        assertNull(Turn.noTarget(0, 5, false));
    }
}
