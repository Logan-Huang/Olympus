package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

class PitGroundTest {
    private static final BlockPos SITE = new BlockPos(100, 70, 200);
    private final Map<Long, LiveTerrain.Cell> seen = new HashMap<>();
    private final BiFunction<Integer, Integer, LiveTerrain.Cell> map = (x, z) -> seen.get(((long) x << 32) | (z & 0xffffffffL));

    private void field(int fromX, int fromZ, int toX, int toZ, int y, String block) {
        for (int x = fromX; x <= toX; x++) for (int z = fromZ; z <= toZ; z++)
            seen.put(((long) (SITE.getX() + x) << 32) | ((SITE.getZ() + z) & 0xffffffffL), new LiveTerrain.Cell(SITE.getX() + x, y, SITE.getZ() + z, block));
    }

    private PitGround looked(BlockPos from) {
        var ground = new PitGround(SITE, from);
        int goes = 0;
        while (!ground.look(map)) goes++;
        assertEquals(1089 / PitGround.PLACES, goes);
        return ground;
    }

    private static boolean outside(BlockPos pos) { return Math.max(Math.abs(pos.getX() - SITE.getX()), Math.abs(pos.getZ() - SITE.getZ())) > 14; }
    private static boolean outside(PitGround.Way way) { return StonePit.outline(way.mouth(), way.ahead()).stream().allMatch(PitGroundTest::outside); }

    @Test void whoeverStandsOnTheWrongSideGoesRoundTheHouse() {
        field(-48, -48, 48, 48, 69, "water");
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
        field(-48, -48, 48, 48, 69, "sand");
        assertTrue(looked(SITE).over());
    }
}
