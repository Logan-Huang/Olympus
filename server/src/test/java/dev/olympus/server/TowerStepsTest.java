package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TowerStepsTest {
    @BeforeAll static void start() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final BlockPos FOOT = new BlockPos(134, 64, 196);

    private static TowerSteps tower(int high) {
        var steps = new TowerSteps();
        for (int i = 0; i < high; i++) steps.laid(FOOT.above(i), Blocks.OAK_PLANKS);
        return steps;
    }

    @Test void theCrewKnowsItsOwn() {
        var steps = tower(3);
        for (int i = 0; i < 3; i++) assertTrue(steps.own(FOOT.above(i)));
        assertFalse(steps.own(FOOT.above(3)));
        assertFalse(steps.own(FOOT.below()));
    }

    /** Broken by whomever, and something else put there. What stood on it has no floor that anybody knows. */
    @Test void aChangeIsForgottenTogetherWithTheStepAbove() {
        var steps = tower(5);
        steps.changed(FOOT.above(2), Blocks.AIR);
        assertFalse(steps.own(FOOT.above(2)) || steps.own(FOOT.above(3)));
        assertTrue(steps.own(FOOT.above(1)) && steps.own(FOOT.above(4)));
        steps.changed(FOOT.above(2), Blocks.OAK_PLANKS);
        assertFalse(steps.own(FOOT.above(2)), "somebody else's board");
    }

    @Test void theGroundUnderTheFootCounts() {
        var steps = tower(2);
        steps.changed(FOOT.below(), Blocks.AIR);
        assertFalse(steps.own(FOOT));
        assertTrue(steps.own(FOOT.above()));
    }

    /** A pillar may begin on a piece of the house, or in the place of one. */
    @Test void aPieceOfTheHouseIsNoStep() {
        var steps = tower(3);
        steps.stays(FOOT);
        assertFalse(steps.own(FOOT));
        assertTrue(steps.own(FOOT.above()) && steps.own(FOOT.above(2)));
    }

    @Test void grassMayGrowOverIt() {
        var steps = new TowerSteps();
        steps.laid(FOOT, Blocks.DIRT);
        steps.changed(FOOT, Blocks.GRASS_BLOCK);
        assertTrue(steps.own(FOOT));
    }

    @Test void theOldestGoFirst() {
        var steps = tower(TowerSteps.MOST + 10);
        assertEquals(TowerSteps.MOST, steps.size());
        assertFalse(steps.own(FOOT.above(9)));
        assertTrue(steps.own(FOOT.above(10)));
    }
}
