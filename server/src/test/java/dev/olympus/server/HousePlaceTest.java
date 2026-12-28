package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HousePlaceTest {
    private static final HousePlace PLACE = new HousePlace(new BlockPos(100, 64, 200), Direction.SOUTH, false);

    @Test void aHouseThatIsBegunIsFoundAgainAtEverySize() {
        // "finish the house" looked one block away from a lodge of 26 by 14 and took it for somebody else's.
        for (int w = 5; w <= 48; w++) for (int l = 5; l <= 48; l++) {
            var corner = new StudioSite.Origin(-7, 70, 12);
            assertEquals(new BlockPos(-7, 70, 12), HousePlace.corner(HousePlace.middle(corner, w, l), w, l), w + " by " + l);
        }
    }

    @Test void itStandsAheadWithAFewStepsToSpare() {
        assertEquals(new BlockPos(100, 64, 216), PLACE.ahead(26, 14));
        var corner = HousePlace.corner(PLACE.ahead(26, 26), 26, 26);
        assertTrue(corner.getZ() - 200 >= 3, "a step of room at " + corner);
    }

    @Test void aHouseFurtherAwaySaysWhere() {
        assertEquals("", PLACE.told(PLACE.ahead(26, 14), 26, 14));
        assertEquals("", PLACE.told(new BlockPos(100, 64, 218), 26, 14), "twelve blocks to the nearest wall");
        assertEquals(" The house goes 13 blocks south of where you asked for it, around 100, 64, 219.",
                PLACE.told(new BlockPos(100, 64, 219), 26, 14));
        assertEquals(" The house goes 28 blocks northwest of where you asked for it, around 67, 64, 173.",
                PLACE.told(new BlockPos(67, 64, 173), 26, 14));
    }

    @Test void behindTheOwnerItSaysHowFar() {
        var middle = HousePlace.middle(new StudioSite.Origin(-44, 67, -23), 26, 14);
        assertEquals(" The house goes 30 blocks north of where you asked for it, around -32, 67, -17.",
                new HousePlace(new BlockPos(-32, 63, 20), Direction.SOUTH, false).told(middle, 26, 14));
    }
}
