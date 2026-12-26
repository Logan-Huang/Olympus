package dev.olympus.server;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SchematicFieldGoalTest {
    private static final Civilization.Goal JOIN = new Civilization.Goal("Help with the house",
            List.of("Join the builders", "Gather or craft missing supplies", "Place ready blocks"),
            0, "On my way to the crew", "");
    private static final String SITE = "building Site Wrenstep Hearth 2 · ";
    private static final String TRIP = SITE + "timber trip · ";

    @Test void fieldWorkDescribesTheActualLegWithoutClaimingDelivery() {
        for (var leg : List.of("scouting north for mangrove_log · 182 blocks",
                "taking clay_ball along", "returning without spruce_log · 85 blocks to go",
                "bringing 1 mangrove_log to the house floor · 13 blocks to go")) {
            var goal = SchematicBuild.fieldGoal(JOIN, TRIP + leg);
            assertEquals(new Civilization.Goal(JOIN.objective(), JOIN.steps(), 1, leg, ""), goal);
        }
        assertSame(JOIN, SchematicBuild.fieldGoal(JOIN, SITE + "following the yard route"));
    }

    @Test void aPausedTripOrUnrelatedJobCannotAdvanceTheGoal() {
        var search = TRIP + "scouting north for mangrove_log";
        var waiting = JOIN.waiting("survival evading a ranged threat");
        for (var state : List.of("survival RECOVER", "survival evading a ranged threat", "returning to " + search,
                "idle", "stopped", TRIP, SITE + "scouting north for spruce_log", SITE + "reading the plan"))
            assertSame(waiting, SchematicBuild.fieldGoal(waiting, state));
        for (var other : List.of(new Civilization.Goal("Collect timber", JOIN.steps(), 0, "waiting", ""),
                new Civilization.Goal(JOIN.objective(), List.of("Return home"), 0, "waiting", ""),
                new Civilization.Goal(JOIN.objective(), JOIN.steps(), 2, "placing", "")))
            assertSame(other, SchematicBuild.fieldGoal(other, search));
    }
}
