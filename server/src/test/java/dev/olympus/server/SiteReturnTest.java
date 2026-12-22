package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** What a crew that takes over a stopped house still needs, and the way out of one. */
class SiteReturnTest {
    @Test void aSecondCrewBringsOnlyWhatIsMissing() {
        var layout = new BuildLayout(Blueprint.cottage("tide", 7, 7, "oak", 0), false);
        for (int worker = 0; worker < 3; worker++) {
            var all = layout.cost(worker);
            assertEquals(all, layout.cost(worker, b -> true));
            var roof = layout.cost(worker, b -> b.y() > 2);
            int owed = roof.values().stream().mapToInt(Integer::intValue).sum();
            assertEquals(layout.upper(worker).size(), owed);
            assertTrue(layout.cost(worker, b -> false).isEmpty());
            // The foreman has no roof side.
            if (worker > 0) assertTrue(owed > 0 && owed < all.values().stream().mapToInt(Integer::intValue).sum());
        }
    }

    @Test void aLadderIsPricedWithTheRoofBoards() {
        var bare = HouseTimber.reserve(java.util.Map.of("oak_planks", 8), List.of(), false);
        var climb = HouseTimber.reserve(java.util.Map.of("oak_planks", 8, "ladder", 3), List.of(), false);
        assertEquals(1, climb.ladders());
        assertEquals(2, climb.sticks());
        assertEquals(bare.logs() + 1, climb.logs());
    }

    @Test void aBagFullOfRubbleMakesRoomButKeepsAWorkingStack() {
        var bag = new ArrayList<Stack>();
        for (int i = 0; i < 7; i++) bag.add(new Stack("cobblestone", i == 3 ? 64 : 60));
        bag.add(new Stack("andesite", 12));
        while (bag.size() < 36) bag.add(new Stack("oak_planks", 40));
        var spare = LightLoad.spare(bag, Set.of());
        assertEquals(LightLoad.ROOM, spare.size());
        assertFalse(spare.contains(3), "the largest stack of cobblestone is kept");
        assertTrue(spare.stream().allMatch(i -> i <= 7), "no timber is thrown away");
        // A house with a cobblestone sill keeps its cobblestone.
        assertEquals(List.of(7), LightLoad.spare(bag, Set.of("cobblestone")));
    }

    @Test void aBagWithRoomIsLeftAlone() {
        var bag = new ArrayList<Stack>();
        for (int i = 0; i < 30; i++) bag.add(new Stack("cobblestone", 64));
        for (int i = 0; i < 6; i++) bag.add(Stack.EMPTY);
        assertTrue(LightLoad.spare(bag, Set.of()).isEmpty());
    }

    @Test void theWayOutIsTheRecordedDoor() {
        var plan = Blueprint.cottage("tide", 7, 7, "oak", 0);
        int door = 0;
        while (plan.blocks().get(door).role() != Blueprint.Role.DOOR) door++;
        var at = plan.blocks().get(door);
        var open = entry(plan, List.of(door == 0 ? 1 : 0));
        assertNull(open.entrance(), "no door has been placed yet");
        var shut = entry(plan, List.of(door));
        assertEquals(at, shut.entrance());
        assertTrue(shut.indoors(13, 64, 23));
        assertFalse(shut.indoors(16, 64, 23), "in the east wall");
        assertFalse(shut.indoors(13, 67, 23), "on the roof");
        assertFalse(shut.indoors(18, 64, 23), "in the yard");
        var inward = shut.inward(at);
        assertTrue(shut.indoors(10 + at.x() + inward[0], 64, 20 + at.z() + inward[1]));
    }

    private static ProjectJournal.Entry entry(Blueprint plan, List<Integer> verified) {
        return new ProjectJournal.Entry(1, "Tide house", "halted", 10, 64, 20, plan.width(), plan.depth(),
                List.of("Atlas", "Athena", "Apollo"), plan.blocks(), verified);
    }
}
