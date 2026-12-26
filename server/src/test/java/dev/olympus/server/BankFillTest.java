package dev.olympus.server;

import dev.olympus.server.BankFill.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

class BankFillTest {
    private static final BlockPos LOW = new BlockPos(4, -58, 4);
    private final Set<BlockPos> dirt = new HashSet<>();
    private final Set<BlockPos> steps = new HashSet<>(Set.of(LOW, LOW.above()));
    private final Set<BlockPos> lids = new HashSet<>();
    private final BankFill bank = new BankFill(null, LOW.above(3).south(), LOW, LOW.above(2), null,
            steps, lids, dirt::contains, dirt::remove, p -> fail("Looking at a step cannot pay for soil"), () -> {});

    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void liftBothEscapeStepsFromTheRimBeforeLandingOnTheUndrawnGround() {
        var soil = Blocks.DIRT.defaultBlockState();
        dirt.addAll(steps);
        assertEquals(Surface.LIFT, bank.surface(LOW.above(), soil));
        dirt.remove(LOW.above());
        assertEquals(Surface.REFUSE, bank.surface(LOW.above(), soil));
        assertEquals(Surface.LIFT, bank.surface(LOW, soil));
        dirt.remove(LOW);
        assertEquals(Surface.LAND, bank.surface(LOW.below(), soil));
        assertEquals(0, bank.placed());
    }

    @Test void refuseUnrecordedSoilReplacementsLidsAndBrokenColumns() {
        var soil = Blocks.DIRT.defaultBlockState();
        assertEquals(Surface.REFUSE, bank.surface(LOW, soil));
        dirt.addAll(steps);
        assertEquals(Surface.REFUSE, bank.surface(LOW, Blocks.COBBLESTONE.defaultBlockState()));
        assertEquals(Surface.REFUSE, bank.surface(LOW, Blocks.GRASS_BLOCK.defaultBlockState()));
        lids.add(LOW);
        assertEquals(Surface.REFUSE, bank.surface(LOW, soil));
        steps.remove(LOW);
        assertEquals(Surface.REFUSE, bank.surface(LOW.above(), soil));
        assertEquals(Surface.REFUSE, bank.surface(LOW, soil));
    }

    @Test void originalStoneStepsStillAllowAControlledDescent() {
        assertEquals(Surface.LAND, bank.surface(LOW.above(), Blocks.COBBLESTONE.defaultBlockState()));
        assertEquals(Surface.LAND, bank.surface(LOW, Blocks.COBBLED_DEEPSLATE.defaultBlockState()));
        assertEquals(Surface.REFUSE, bank.surface(LOW.above(2), Blocks.COBBLESTONE.defaultBlockState()));
    }
}
