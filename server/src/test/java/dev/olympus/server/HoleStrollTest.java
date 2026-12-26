package dev.olympus.server;

import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HoleStrollTest {
    private static final At HERE = new At(274, 74, 101);
    private static final BlockPos START = new BlockPos(HERE.x(), HERE.y(), HERE.z());

    @BeforeAll static void setup() { ClickBench.start(); }

    private static final class Patch implements HolePlan.Ground {
        final Map<BlockPos, Integer> exits = new HashMap<>();
        final Set<BlockPos> refused = new HashSet<>();
        final HoleSight.ExitCosts costs = new HoleSight.ExitCosts(refused, exits);
        final Map<BlockPos, Kind> changed = new HashMap<>();

        void remember(BlockPos exit) {
            exits.putAll(HoleWatch.exitCosts(Map.of(exit, 150), true));
        }

        @Override public Kind kind(At pos) {
            return changed.getOrDefault(HoleSight.pos(pos), pos.y() < HERE.y() ? Kind.FIRM : Kind.OPEN);
        }
        @Override public int cut(At pos) { return HolePlan.NEVER; }
        @Override public boolean loose(At pos) { return false; }
        @Override public boolean gift(At pos) { return false; }
        @Override public int dislike(At pos) { return costs.dislike(HoleSight.pos(pos), null); }
        @Override public int strollCost(At start, At from, At to) { return costs.strollCost(start, from, to); }
    }

    @Test void freeStrollFromPreviousExit() { leave(START); }
    @Test void freeStrollFromOneAbovePreviousExit() { leave(START.below()); }

    private void leave(BlockPos previous) {
        var patch = new Patch();
        var control = HolePlan.away(patch, HERE, 1, 0);
        assertFalse(control.isEmpty());
        assertTrue(control.stream().allMatch(s -> s.act() == HolePlan.Act.WALK && s.cuts().isEmpty()));
        patch.remember(previous);
        assertEquals(25, HolePlan.pocket(patch, HERE).cells().size());
        for (var side : HolePlan.Side.values()) assertEquals(HolePlan.REFUSED, patch.dislike(HERE.relative(side)));
        assertEquals(control, HolePlan.away(patch, HERE, 1, 0));
    }

    @Test void turnOutOfTheRadiusButNeverWalkBackIntoIt() {
        var patch = new Patch();
        patch.remember(START);
        for (var blocked : Set.of(START.west(), START.north(), START.south(), START.east(2), START.east().north()))
            patch.changed.put(blocked, Kind.BAD);
        var steps = HolePlan.away(patch, HERE, 1, 0);
        assertTrue(steps.size() >= 3);
        var first = HoleSight.at(START.east());
        var corner = HoleSight.at(START.east().south());
        assertEquals(first, steps.getFirst().to());
        assertEquals(corner, steps.get(1).to());
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, corner, first));
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, first, HERE));
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, HoleSight.at(START.east(2)), first));
        assertEquals(HolePlan.REFUSED, patch.strollCost(first, first, corner));
    }

    @Test void keepExplicitRefusalsOtherExitsAndOrdinaryPitCosts() {
        var patch = new Patch();
        var east = HoleSight.at(START.east());
        patch.remember(START);
        patch.refused.add(START.east());
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, HERE, east));
        patch.refused.clear();
        patch.remember(START.east(2));
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, HERE, east));
        patch.exits.clear();
        patch.remember(START.above());
        assertEquals(HolePlan.REFUSED, patch.strollCost(HERE, HERE, east));
        patch.exits.clear();
        patch.exits.putAll(HoleWatch.exitCosts(Map.of(START, 150), false));
        assertEquals(150, patch.strollCost(HERE, HERE, east));
        assertEquals(150, patch.dislike(east));
    }

    @Test void aPreviousLandingCannotAuthorizeWaterUnknownGroundOrAnElevationChange() {
        var patch = new Patch();
        patch.remember(START);
        patch.changed.put(START.north(), Kind.WET);
        patch.changed.put(START.south().below(), Kind.UNKNOWN);
        patch.changed.put(START.west(), Kind.FIRM);
        patch.changed.put(START.east().below(), Kind.OPEN);
        assertTrue(HolePlan.away(patch, HERE, 1, 0).isEmpty());
    }
}
