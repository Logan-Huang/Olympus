package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RockLooksTest {
    private static final BlockPos HOME = new BlockPos(0, 94, 20);

    @Test void theSamePlaceIsNotLookedAtTwice() {
        var looks = new RockLooks();
        assertTrue(looks.worth(HOME));
        looks.none(HOME);
        assertFalse(looks.worth(HOME));
        assertFalse(looks.worth(HOME.offset(10, 3, -12)));
        assertTrue(looks.worth(HOME.offset(16, 0, 0)));
        assertFalse(looks.over());
    }

    @Test void aWalkThatEndsDoesNotSetTheCountBack() {
        var looks = new RockLooks();
        looks.none(HOME);
        looks.walked();
        assertFalse(looks.worth(HOME.offset(5, 0, 5)));
        looks.none(HOME.offset(20, 0, 0));
        assertTrue(looks.over());
        looks.walked();
        looks.walked();
        assertTrue(looks.over());
        assertFalse(looks.worth(HOME));
    }

    @Test void twoWalksToNowhereAreEnoughAsWell() {
        var looks = new RockLooks();
        looks.none(HOME);
        looks.walked();
        assertFalse(looks.over());
        looks.walked();
        assertTrue(looks.over());
    }

    @Test void onlyStonesBeginANewSearch() {
        var looks = new RockLooks();
        looks.none(HOME);
        looks.none(HOME.offset(40, 0, 0));
        assertTrue(looks.over());
        looks.found();
        assertFalse(looks.over());
        assertTrue(looks.worth(HOME));
    }
}
