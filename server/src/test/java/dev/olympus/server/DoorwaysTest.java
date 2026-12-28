package dev.olympus.server;

import dev.olympus.server.HomeStores.Building;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DoorwaysTest {
    private static final Building HOUSE = new Building("Cottage", new BlockPos(156, 68, 178), new BlockPos(164, 74, 186));
    private static final BlockPos DOOR = new BlockPos(156, 69, 181), FURNACE = new BlockPos(152, 68, 179), WALL = new BlockPos(162, 68, 191), ROOM = new BlockPos(159, 69, 182);

    @Test void noWayLeadsThroughAHouseThatHasNothingToDoWithIt() {
        assertTrue(Doorways.barred(List.of(HOUSE), DOOR, FURNACE, WALL));
        assertTrue(Doorways.barred(List.of(HOUSE), DOOR.above(), FURNACE, WALL));
    }

    @Test void whoeverGoesThereOrIsInItUsesTheDoor() {
        assertFalse(Doorways.barred(List.of(HOUSE), DOOR, FURNACE, ROOM));
        assertFalse(Doorways.barred(List.of(HOUSE), DOOR, ROOM, WALL));
        assertFalse(Doorways.barred(List.of(HOUSE), DOOR, DOOR, WALL), "in the doorway itself");
    }

    @Test void doorsOfNobodysHouseStayAsTheyWere() {
        assertFalse(Doorways.barred(List.of(), DOOR, FURNACE, WALL));
        assertFalse(Doorways.barred(List.of(HOUSE), DOOR.west(5), FURNACE, WALL));
    }

    @Test void oneWallForTwoHouses() {
        var next = new Building("Annex", new BlockPos(148, 68, 178), new BlockPos(156, 74, 186));
        assertFalse(Doorways.barred(List.of(HOUSE, next), DOOR, new BlockPos(150, 69, 181), WALL));
        assertFalse(Doorways.barred(List.of(next, HOUSE), DOOR, new BlockPos(150, 69, 181), WALL));
    }
}
