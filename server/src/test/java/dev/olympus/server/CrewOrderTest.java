package dev.olympus.server;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrewOrderTest {
    @Test void preferTheRoomierBuildUntilItsOpenWorkRunsLow() {
        double cottage = CrewOrder.volunteerDemand(7, 7, 142, 9);
        assertTrue(CrewOrder.volunteerDemand(26, 13, 1104, 5) > cottage);
        assertTrue(CrewOrder.volunteerDemand(26, 13, 3, 5) < cottage);
        assertTrue(CrewOrder.volunteerDemand(7, 7, 142, 4) > cottage);
    }

    private final List<Integer> six = List.of(1,2,3,4,5,6);
    @Test void failedWalkDelaysOnlyThatWorkerAtThatSite() {
        var oakbrook = new ConstructionJob.Approaches();
        var other = new ConstructionJob.Approaches();
        var artemis = new Agent("Artemis", "Artemis");
        oakbrook.failed(artemis, 1200);
        assertFalse(oakbrook.ready(artemis, 1240));
        assertTrue(oakbrook.ready(new Agent("Hestia", "Hestia"), 1240));
        assertTrue(other.ready(artemis, 1240));
        assertTrue(oakbrook.ready(artemis, 1800));
    }

    @Test void backfillsEveryMovedWorkerBeforeDispatch() {
        var plan = CrewOrder.plan(List.of(2,1,5),six,List.of(List.of(1,2,3)));
        assertEquals(Map.of(1,4,2,6),plan.replacements());
        assertEquals(List.of(2,1,5),plan.crew());
    }
    @Test void splitsAnOversizedCrewAndFillsMissingSeats() {
        var plan = CrewOrder.plan(List.of(1),six,List.of(six));
        assertEquals(List.of(1,5,6),plan.crew());
        assertEquals(Set.of(1,5,6),plan.release());
        assertTrue(plan.replacements().isEmpty());
    }
    @Test void rejectsShortageOfflineAndDuplicates() {
        var first=List.of(List.of(1,2,3));
        assertThrows(IllegalStateException.class,()->CrewOrder.plan(List.of(1,2,3,4),six,first));
        assertThrows(IllegalStateException.class,()->CrewOrder.plan(List.of(1,2,7),six,first));
        assertThrows(IllegalArgumentException.class,()->CrewOrder.plan(List.of(1,2,2),six,first));
    }
    @Test void fiveConcurrentCrewsCanUseAllFifteenResidents() {
        var team = java.util.stream.IntStream.rangeClosed(1,15).boxed().toList();
        var earlier = List.of(team.subList(0,3),team.subList(3,6),team.subList(6,9),team.subList(9,12));
        assertEquals(Map.of(1,13,4,14,10,15),CrewOrder.plan(List.of(1,4,10),team,earlier).replacements());
    }
}
