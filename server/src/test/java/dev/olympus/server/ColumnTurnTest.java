package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ColumnTurnTest {
    private static final BlockPos TOP = new BlockPos(3, 5, 5);
    private final Set<BlockPos> column = Set.of(TOP, TOP.below(), TOP.below(2));
    private final ColumnTurn<String> turns = new ColumnTurn<>();

    @Test void whoeverTookTheTopGoesOnWithTheNextOne() {
        turns.took("bot19", TOP, column::contains, 100);
        assertTrue(turns.others("bot24", TOP.below(), 101));
        assertFalse(turns.others("bot19", TOP.below(), 101));
        assertFalse(turns.others("bot24", TOP.below(2), 101), "only the next one is taken");
    }

    @Test void aTurnThatNobodyUsesEndsSoon() {
        turns.took("bot19", TOP, column::contains, 100);
        assertFalse(turns.others("bot24", TOP.below(), 100 + ColumnTurn.TURN));
    }

    @Test void aBuilderHasOneTurnAtATime() {
        turns.took("bot19", TOP, column::contains, 100);
        turns.took("bot19", TOP.offset(9, 0, 0), column::contains, 110);
        assertFalse(turns.others("bot24", TOP.below(), 111), "it went to another place");
        turns.took("bot19", TOP, column::contains, 120);
        turns.took("bot24", TOP.below(), column::contains, 130);
        assertTrue(turns.others("bot19", TOP.below(2), 131));
    }

    @Test void nothingIsKeptBelowTheLastBlock() {
        turns.took("bot19", TOP.below(2), column::contains, 100);
        assertFalse(turns.others("bot24", TOP.below(3), 101));
    }
}
