package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TimberExitTest {
    private static final PortalCourt COURT = new PortalCourt(-65, 94, -2, 37, 29, -47, 15);
    private static final BlockPos START = new BlockPos(-42, 109, 9);
    private static final BlockPos DOOR = new BlockPos(-47, 109, 15);

    @Test void onlyTheThresholdIsCheckedFromInside() {
        var posts = List.of(DOOR.above().east(), DOOR.above().west());
        var exit = TimberExit.visible(COURT, START, posts::contains, at -> {
            assertEquals(DOOR, at);
            return true;
        });
        assertEquals(new TimberExit(DOOR, DOOR.south()), exit);
    }

    @Test void neitherASealedDoorNorAnUnseenFrameCountsAsAnExit() {
        assertNull(TimberExit.visible(COURT, START, wall -> true, at -> false));
        for (var unseen : List.of(DOOR.above().east(), DOOR.above().west()))
            assertNull(TimberExit.visible(COURT, START, at -> !at.equals(unseen), at -> fail("No visible doorway")));
    }

    @Test void ignoreOutsideStartsDistantRoomsAndPlansWithoutAnEntrance() {
        for (var feet : List.of(DOOR.south(), DOOR, DOOR.west(), DOOR.north(11)))
            assertNull(TimberExit.visible(COURT, feet, at -> fail("Unnecessary look"), at -> true));
        var blank = new PortalCourt(-65, 94, -2, 37, 29, null, null);
        assertNull(TimberExit.visible(blank, START, at -> fail("Missing door"), at -> true));
    }

    @Test void anotherHouseCanFaceWest() {
        var west = new PortalCourt(0, 0, 0, 13, 13, 1, 6);
        var door = new BlockPos(1, 45, 6);
        var posts = List.of(door.above().north(), door.above().south());
        assertEquals(new TimberExit(door, door.west()),
                TimberExit.visible(west, door.east(4), posts::contains, door::equals));
        assertNull(TimberExit.visible(west, door.west(), posts::contains, door::equals));
    }

    @Test void onlyCloseExteriorStartsCanLookForStepsInFrontOfTheDoor() {
        assertEquals(Direction.SOUTH, TimberExit.outward(COURT, DOOR.south().west()));
        assertEquals(Direction.SOUTH, TimberExit.outward(COURT, DOOR.south(2).west()));
        for (var feet : List.of(START, DOOR, DOOR.south(5), DOOR.south().east(3)))
            assertNull(TimberExit.outward(COURT, feet));
        assertNull(TimberExit.outward(new PortalCourt(0, 0, 0, 9, 9, null, null), DOOR));
        var east = new PortalCourt(0, 0, 0, 9, 9, 7, 4);
        assertEquals(Direction.EAST, TimberExit.outward(east, new BlockPos(8, 20, 3)));
    }

    @Test void onlyDryStraightBottomStairsDescendInTheObservedDirection() {
        ClickBench.start();
        var step = ClickBench.state("cobblestone_stairs[facing=north]");
        assertTrue(TimberExit.downhill(step, Direction.SOUTH));
        for (var direction : List.of(Direction.NORTH, Direction.EAST, Direction.WEST))
            assertFalse(TimberExit.downhill(step, direction));
        for (var change : List.of("half=top", "waterlogged=true", "shape=inner_left", "shape=outer_right"))
            assertFalse(TimberExit.downhill(ClickBench.state("cobblestone_stairs[facing=north," + change + "]"), Direction.SOUTH));
        assertFalse(TimberExit.downhill(ClickBench.state("cobblestone"), Direction.SOUTH));
    }
}
