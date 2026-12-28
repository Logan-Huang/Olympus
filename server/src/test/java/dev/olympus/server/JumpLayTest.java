package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JumpLayTest {
    /** The jump of a player: 0.42 up in the first tick, then gravity and drag as in the game. */
    private static double[] arc() {
        var feet = new double[12];
        double y = 0, speed = 0.42;
        for (int tick = 0; tick < feet.length; tick++) {
            feet[tick] = y = Math.max(0, y + speed);
            speed = (speed - 0.08) * 0.98;
        }
        return feet;
    }

    @Test void theEyesAreOverTheThirdBlockForLongEnoughToLayThree() {
        int high = 0;
        for (double feet : arc()) if (JumpLay.high(feet, 0)) {
            high++;
            assertTrue(feet + SchematicPlace.EYE > JumpLay.UP + 0.4, "over the top of the second block");
        }
        // One click in two ticks.
        assertEquals(6, high);
    }

    @Test void theSearchBeforehandLooksFromNoHigherThanTheJumpGets() {
        double most = 0;
        for (double feet : arc()) most = Math.max(most, feet);
        assertTrue(JumpLay.TOP < most, "" + most);
        // A player is 1.8 high. Under a ceiling three blocks up the head stops there.
        assertTrue(JumpLay.TOP < JumpLay.PEAK && JumpLay.PEAK < 3 - 1.8);
    }

    @Test void fromTheGroundThatFaceDoesNotShow() { assertTrue(SchematicPlace.EYE < JumpLay.UP); }

    @Test void theNearestCellsComeFirstAndNoneOverTheHead() {
        assertEquals(48, JumpLay.CELLS.size());
        assertEquals(1, JumpLay.CELLS.getFirst().distManhattan(new BlockPos(0, JumpLay.UP, 0)));
        assertTrue(JumpLay.CELLS.stream().allMatch(at -> at.getY() == JumpLay.UP && (at.getX() != 0 || at.getZ() != 0)));
    }

    @Test void nobodyJumpsWithADeepDropBeside() {
        var feet = new BlockPos(0, 8, 0);
        assertFalse(JumpLay.edge(cell -> cell.getY() == 7, feet), "a floor");
        assertFalse(JumpLay.edge(cell -> cell.getY() == 5, feet), "a step of earth two blocks high in the yard");
        assertTrue(JumpLay.edge(cell -> cell.getY() == 4, feet), "a fall of three and more");
        assertTrue(JumpLay.edge(cell -> cell.getY() == 7 && cell.getX() < 1, feet), "the edge of a roof");
        assertFalse(JumpLay.edge(cell -> cell.getY() == 7 && cell.getX() < 1 || cell.getX() == 1 && cell.getY() == 8, feet), "a wall stands on it");
    }

    @Test void aStepOrASlabIsNoJump() {
        assertFalse(JumpLay.high(64.5, 64));
        assertTrue(JumpLay.high(65.0, 64));
    }
}
