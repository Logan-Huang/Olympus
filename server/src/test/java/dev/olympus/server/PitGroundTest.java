package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PitGroundTest {
    private static final BlockPos SITE = new BlockPos(100, 70, 200);
    private LandMap map = new LandMap();

    private void field(int fromX, int fromZ, int toX, int toZ, int y, String block) {
        for (int x = fromX; x <= toX; x++) for (int z = fromZ; z <= toZ; z++)
            map.seen(SITE.getX() + x, y, SITE.getZ() + z, block);
    }

    private java.util.function.ToIntFunction<BlockPos> doubt = mouth -> 1;

    private PitGround looked(BlockPos from) {
        var ground = new PitGround(SITE, from, doubt);
        int goes = 0;
        while (!ground.look(map)) goes++;
        assertEquals(625 / PitGround.PLACES, goes);
        return ground;
    }

    private static boolean outside(BlockPos pos) { return Math.max(Math.abs(pos.getX() - SITE.getX()), Math.abs(pos.getZ() - SITE.getZ())) > 14; }
    private static boolean outside(PitGround.Way way) { return StonePit.outline(way.mouth(), way.ahead()).stream().allMatch(PitGroundTest::outside); }

    @Test void whoeverStandsOnTheWrongSideGoesRoundTheHouse() {
        for (int x = -48; x <= 48; x += 4) if (x < -48 || x > -10) field(x, -48, x + 3, 48, 69, "water");
        field(-46, -12, -10, 12, 69, "grass_block");
        var ground = looked(SITE.offset(16, 0, 0));
        PitGround.Way way = null;
        while (way == null && !ground.over()) way = ground.best(PitGroundTest::outside);
        assertNotNull(way);
        assertEquals(70, way.mouth().getY());
        assertTrue(way.mouth().getX() < SITE.getX() - 14 && way.mouth().getX() >= SITE.getX() - 24, way.toString());
    }

    /** On seed 1 somebody dug for 2,000 ticks at a stair that led into the sea. */
    @Test void noPitBesideWater() {
        field(-48, -48, 48, 48, 69, "grass_block");
        for (int x = -48; x <= 48; x += 8) field(x, -48, x, 48, 69, "water");
        assertTrue(looked(SITE).over());
    }

    @Test void theNearestSideComesFirstAndRefusedPlacesDoNotComeAgain() {
        field(-48, -48, 48, 48, 69, "dirt");
        var ground = looked(SITE.offset(16, 0, 0));
        PitGround.Way first = null;
        while (first == null) first = ground.best(PitGroundTest::outside);
        assertTrue(first.mouth().getX() > SITE.getX() + 14, first.toString());
        var gone = first;
        PitGround.Way second = null;
        while (second == null) second = ground.best(way -> outside(way) && StonePit.flat(way.mouth(), gone.mouth()) >= StonePit.APART);
        assertTrue(second.cost() >= first.cost());
    }

    /** Rock is known some way off in the west. Whoever has only a few steps more goes there, and nobody walks round the whole house for it. */
    @Test void aPlaceWithRockForSureIsWorthAWalk() {
        field(-48, -48, 48, 48, 69, "dirt");
        doubt = mouth -> mouth.getX() < SITE.getX() - 30 ? 0 : 1;
        var ground = looked(SITE.offset(-10, 0, 0));
        PitGround.Way way = null;
        while (way == null) way = ground.best(PitGroundTest::outside);
        assertTrue(way.mouth().getX() < SITE.getX() - 30, way.toString());
        ground = looked(SITE.offset(46, 0, 0));
        way = null;
        while (way == null) way = ground.best(PitGroundTest::outside);
        assertTrue(way.mouth().getX() > SITE.getX() + 14, way.toString());
    }

    @Test void whatNobodyHasSeenIsNoPlace() {
        assertTrue(looked(SITE).over());
        assertNull(looked(SITE).best(way -> true));
        // A strip that is too narrow to know what lies beside the steps.
        field(-48, 0, 48, 0, 69, "grass_block");
        assertTrue(looked(SITE).over());
    }

    @Test void noStairDownABankAndNoRoomUnderSand() {
        // The land falls to the east, one block with every two.
        for (int x = -48; x <= 48; x++) field(x, -48, x, 48, 69 - Math.floorDiv(x, 2), "grass_block");
        var slope = looked(SITE);
        int ways = 0;
        while (!slope.over()) {
            var way = slope.best(any -> true);
            assertNotEquals(net.minecraft.core.Direction.EAST, way.ahead());
            ways++;
        }
        assertTrue(ways > 0);
        map = new LandMap();
        field(-48, -48, 48, 48, 69, "sand");
        assertTrue(looked(SITE).over());
        // A beach with a meadow behind it.
        field(-48, -48, 48, -20, 70, "grass_block");
        var beach = looked(SITE);
        while (!beach.over()) assertTrue(beach.best(any -> true).mouth().getZ() < SITE.getZ() - 20);
    }

    /** From the site the crew sees the top of a meadow here and there, and the grass and the leaves hide the rest. */
    @Test void aMeadowSeenHereAndThereIsEnough() {
        for (int x = -48; x < 48; x += 8) for (int z = -48; z < 48; z += 4) field(x + (z & 4), z, x + (z & 4), z, 69, "grass_block");
        field(-48, -48, 48, 48, 70, "short_grass");
        var sparse = looked(SITE);
        assertFalse(sparse.over());
        double first = sparse.best(any -> true).cost();
        field(-48, -48, 48, 48, 69, "grass_block");
        assertTrue(looked(SITE).best(any -> true).cost() < first, "ground that shows is better");
    }

    @Test void theGroundIsWhatIsHighestAndTheFurthestIsForgotten() {
        map.seen(8, 69, 8, "grass_block");
        map.seen(9, 58, 9, "stone");
        map.seen(9, 72, 9, "oak_planks");
        assertEquals(69, map.at(11, 11).y());
        assertNull(map.at(12, 8));
        map.seen(-1, 62, -1, "water");
        assertTrue(map.at(-4, -4).wet() && !map.at(-4, -4).firm());
        assertTrue(map.wet(-1, -1) && !map.wet(-2, -1) && !map.wet(-1, -2) && !map.wet(3, 3));
        assertNull(map.at(0, 0));
        for (int i = 0; i < 2 * LandMap.MOST; i++) map.seen(1000 + LandMap.SIZE * i, 64, 0, "dirt");
        assertEquals(LandMap.MOST, map.size());
        assertNull(map.at(8, 8));
    }
}
