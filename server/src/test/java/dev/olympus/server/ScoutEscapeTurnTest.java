package dev.olympus.server;

import dev.olympus.server.MaterialTrip.Cargo;
import dev.olympus.server.MaterialTrip.Receipt;
import dev.olympus.server.MaterialTrip.Turn;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class ScoutEscapeTurnTest {
    private static final BlockPos HOME = new BlockPos(-47, 107, 12);
    private static final BlockPos BANK = new BlockPos(430, 63, 303);
    private static final BlockPos LANDING = new BlockPos(452, 71, 319);
    private static final Map<String, Integer> PACK = Map.of("bread", 2, "dirt", 8);

    @Test void finalLocalEscapeCanTurnAnEmptyScoutOntoItsOwnTrail() {
        // Observed bot17 rescue starts. The breadcrumbs and pack are synthetic.
        var rounds = new HoleWatch.Rounds();
        int[][] starts = {{454,66,327,0,0}, {454,66,328,18,1}, {452,71,319,36,0},
                {452,71,320,57,1}, {452,71,321,69,2}, {451,72,324,190,3}};
        for (var start : starts) {
            rounds.begins(start[0], start[1], start[2], start[3] * 20);
            assertEquals(start[4], rounds.count);
        }
        var trail = List.of(HOME, BANK, LANDING.west());
        assertEquals(Turn.BLOCKED_ROUTE, MaterialTrip.escapeTurn(null, trail, LANDING, PACK, Map.of("dirt", 8)));
        var back = new ArrayList<>(trail);
        assertEquals(BANK, MaterialTrip.returnGoal(back, LANDING, null, 0, 0));
        assertEquals(HOME, MaterialTrip.returnGoal(back, BANK, null, 0, 0));
        assertNull(MaterialTrip.returnGoal(back, HOME, null, 0, 0));
    }

    @Test void declineWhenTheOnlyPointLeftWouldBeHomeOrTheLanding() {
        for (var trail : List.of(List.of(HOME), List.of(HOME, LANDING.west(4)), List.of(HOME, HOME)))
            assertNull(MaterialTrip.escapeTurn(null, trail, LANDING, PACK, PACK));
        assertNull(MaterialTrip.escapeTurn(null, List.of(HOME, BANK), HOME.east(3), PACK, PACK));
    }

    @Test void noNewCargoAndNoOverrideOfAnExistingTurn() {
        var trail = List.of(HOME, BANK);
        for (var got : List.of(Map.of("spruce_log", 1), Map.of("clay_ball", 1), Map.of("dirt", 9)))
            assertNull(MaterialTrip.escapeTurn(null, trail, LANDING, PACK, got));
        for (var pending : Turn.values())
            assertNull(MaterialTrip.escapeTurn(pending, trail, LANDING, PACK, PACK));
    }

    @Test void paidSandSurvivesALaterClayMissWithoutCountingAsTimber() {
        var trail = List.of(HOME, BANK, LANDING.west());
        var now = Map.of("bread", 1, "dirt", 8, "sand", 6);
        assertNull(MaterialTrip.escapeTurn(null, trail, LANDING, PACK, now));
        int paid = MaterialTrip.settledSand(0, "sand", 6, Skill.Outcome.SUCCESS, 6, 6, 6);
        paid = MaterialTrip.settledSand(paid, "clay_ball", 8, Skill.Outcome.FAILED, 0, 0, 0);
        assertEquals(6, paid);
        assertEquals(Turn.BLOCKED_ROUTE, MaterialTrip.escapeTurn(null, trail, LANDING, PACK, now, paid));
        assertNull(MaterialTrip.escapeTurn(null, List.of(HOME, LANDING), LANDING, PACK, now, paid));
        for (var pending : Turn.values())
            assertNull(MaterialTrip.escapeTurn(pending, trail, LANDING, PACK, now, paid));
        var back = new ArrayList<>(trail);
        assertEquals(BANK, MaterialTrip.returnGoal(back, LANDING, null, 0, 0));
        assertEquals(HOME, MaterialTrip.returnGoal(back, BANK, null, 0, 0));
    }

    @Test void bothStopsMustStillBeInThePackAboveTheDepartureCount() {
        var trail = List.of(HOME, BANK);
        var before = Map.of("sand", 2);
        int paid = MaterialTrip.settledSand(0, "sand", 6, Skill.Outcome.SUCCESS, 2, 2, 2);
        paid = MaterialTrip.settledSand(paid, "sand", 4, Skill.Outcome.SUCCESS, 4, 4, 4);
        assertEquals(Turn.BLOCKED_ROUTE, MaterialTrip.escapeTurn(null, trail, LANDING, before, Map.of("sand", 8), paid));
        for (var now : List.of(Map.<String, Integer>of(), before, Map.of("sand", 6), Map.of("sand", 7), Map.of("sand", 9),
                Map.of("sand", 8, "mangrove_log", 1), Map.of("sand", 8, "clay_ball", 1)))
            assertNull(MaterialTrip.escapeTurn(null, trail, LANDING, before, now, paid));
    }

    @Test void unverifiedOrMixedGainsCannotBeClearedByALaterStop() {
        for (int invalid : List.of(
                MaterialTrip.settledSand(0, "sand", 6, Skill.Outcome.SUCCESS, 6, 5, 6),
                MaterialTrip.settledSand(0, "sand", 6, Skill.Outcome.SUCCESS, 6, 6, 5),
                MaterialTrip.settledSand(0, "sand", 5, Skill.Outcome.SUCCESS, 6, 6, 6),
                MaterialTrip.settledSand(0, "sand", 6, Skill.Outcome.FAILED, 6, 6, 6),
                MaterialTrip.settledSand(6, "clay_ball", 8, Skill.Outcome.SUCCESS, 4, 1, 4))) {
            int after = MaterialTrip.settledSand(invalid, "sand", 6, Skill.Outcome.SUCCESS, 6, 6, 6);
            assertNull(MaterialTrip.escapeTurn(null, List.of(HOME, BANK), LANDING, PACK, Map.of("sand", 6), after));
        }
    }

    @Test void fourSeparateClayCutsPaySixteenBallsAndSurviveAnEmptyStop() {
        var receipt = Receipt.EMPTY;
        for (int due : List.of(16, 12, 8, 4))
            receipt = receipt.settle(Cargo.of("clay_ball"), due, Skill.Outcome.SUCCESS, 4, 1, 4);
        assertEquals(new Receipt(Cargo.CLAY, 16), receipt);
        receipt = receipt.settle(Cargo.SAND, 6, Skill.Outcome.FAILED, 0, 0, 0);
        var trail = List.of(HOME, BANK);
        var now = Map.of("clay_ball", 16);
        assertEquals(Turn.BLOCKED_ROUTE, MaterialTrip.escapeTurn(null, trail, LANDING, PACK, now, receipt));
        assertNull(MaterialTrip.escapeTurn(Turn.FULL_PACK, trail, LANDING, PACK, now, receipt));
        assertNull(MaterialTrip.escapeTurn(null, List.of(HOME), LANDING, PACK, now, receipt));
    }

    @Test void onlyTheIncreaseOverStartingClayCountsAndStartingSandIsNotANewGain() {
        var before = Map.of("sand", 6, "clay_ball", 4);
        var receipt = Receipt.EMPTY.settle(Cargo.CLAY, 16, Skill.Outcome.SUCCESS, 12, 3, 12);
        var trail = List.of(HOME, BANK);
        assertEquals(Turn.BLOCKED_ROUTE, MaterialTrip.escapeTurn(null, trail, LANDING, before,
                Map.of("sand", 6, "clay_ball", 16), receipt));
        for (var now : List.of(before, Map.of("clay_ball", 12), Map.of("clay_ball", 15), Map.of("clay_ball", 17),
                Map.of("clay_ball", 16, "sand", 7), Map.of("clay_ball", 16, "spruce_log", 1)))
            assertNull(MaterialTrip.escapeTurn(null, trail, LANDING, before, now, receipt));
    }

    @Test void partialUnverifiedUnknownAndMixedStopsStayIneligible() {
        var clay = Receipt.EMPTY.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 4, 1, 4);
        var sand = Receipt.EMPTY.settle(Cargo.SAND, 6, Skill.Outcome.SUCCESS, 6, 6, 6);
        for (var bad : List.of(
                Receipt.EMPTY.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 3, 1, 3),
                Receipt.EMPTY.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 4, 1, 3),
                Receipt.EMPTY.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 4, 0, 4),
                Receipt.EMPTY.settle(Cargo.CLAY, 3, Skill.Outcome.SUCCESS, 4, 1, 4),
                Receipt.EMPTY.settle(Cargo.CLAY, 4, Skill.Outcome.FAILED, 4, 1, 4),
                Receipt.EMPTY.settle(Cargo.of("gravel"), 4, Skill.Outcome.SUCCESS, 4, 4, 4),
                clay.settle(Cargo.SAND, 6, Skill.Outcome.SUCCESS, 6, 6, 6),
                sand.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 4, 1, 4))) {
            assertEquals(Receipt.INVALID, bad.settle(Cargo.CLAY, 4, Skill.Outcome.SUCCESS, 4, 1, 4));
            assertNull(MaterialTrip.escapeTurn(null, List.of(HOME, BANK), LANDING, PACK, PACK, bad));
        }
    }
}
