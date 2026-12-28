package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MineEntranceTest {
    @Test void onlyBesideTheEntranceIsAMinerOut() {
        var entrance = new BlockPos(0, 70, 0);
        assertTrue(MineTrail.beside(new BlockPos(10, 72, 3), entrance, 60));
        // A ravine is open to the sky as well.
        assertFalse(MineTrail.beside(new BlockPos(10, 45, 3), entrance, 60));
        assertFalse(MineTrail.beside(new BlockPos(30, 70, 0), entrance, 200));
        // The last treads are climbed as ever.
        assertFalse(MineTrail.beside(new BlockPos(3, 67, 0), entrance, 3));
        assertFalse(MineTrail.beside(new BlockPos(0, 66, 12), entrance, 13));
    }

    @Test void daylightAtTheHeightOfTheEntranceIsHome() {
        // Two blocks over the last tread, as the miner who tried it 22 times.
        assertTrue(MineTrail.out(new BlockPos(148, 72, 126), new BlockPos(148, 70, 126)));
        assertTrue(MineTrail.out(new BlockPos(170, 74, 126), new BlockPos(148, 70, 126)));
        assertFalse(MineTrail.out(new BlockPos(148, 62, 126), new BlockPos(148, 70, 126)), "in the ravine under it");
        assertFalse(MineTrail.out(new BlockPos(190, 70, 126), new BlockPos(148, 70, 126)), "somewhere else");
        assertFalse(MineTrail.out(new BlockPos(177, 70, 149), new BlockPos(178, 73, 151)), "in the shaft under the mouth, with earth on the next tread");
    }

    @Test void onlyWhoeverMayEatStopsOnTheWay() {
        assertTrue(MineTrail.goesOn(20, 20));
        assertTrue(MineTrail.goesOn(13, 17));
        // The same bounds as for a meal out there, so that nobody goes past one.
        for (int food = 0; food <= 20; food++) for (int health = 1; health <= 20; health++)
            if (FieldMeal.needed(food, health, 1, 0)) assertFalse(MineTrail.goesOn(food, health), food + " " + health);
    }
}
