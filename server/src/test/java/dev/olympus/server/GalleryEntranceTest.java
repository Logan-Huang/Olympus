package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GalleryEntranceTest {
    private static ProjectJournal.Entry entry(Blueprint plan, List<Integer> paid) {
        return new ProjectJournal.Entry(1, "Rustic house", "halted", -21, 91, 38, plan.width(), plan.depth(),
                List.of("Artemis", "Hades", "Demeter"), plan.blocks(), paid);
    }

    private static List<Integer> center(Blueprint plan) {
        var layout = new BuildLayout(plan, false);
        return layout.local().blocks().stream().filter(b -> b.y() <= 2 && layout.lowerColumn(b) == 5)
                .map(layout::world).map(plan.blocks()::indexOf).toList();
    }

    @Test void paidDoorLightAndRearTrimCanBeRejoinedInEachRotation() {
        for (int rotation = 0; rotation < 4; rotation++) {
            var plan = Blueprint.house("rustic", 11, 7, "oak", rotation);
            var paid = center(plan);
            assertEquals(5, paid.size());
            assertEquals(262, plan.blocks().size());
            var restored = GalleryEntrance.paid(entry(plan, paid));
            assertNotNull(restored);
            assertEquals(5, restored.receipts().size());
            assertTrue(restored.receipts().contains(plan.door()));
            assertTrue(restored.temporary().isEmpty());
            assertFalse(restored.westComplete());
        }
    }

    @Test void anUnlitDoorRequiresEveryStructuralReceiptAndCreditsNoLamp() {
        for (int rotation = 0; rotation < 4; rotation++) {
            var draft = Blueprint.cottage("nordic", 11, 7, "oak", rotation);
            for (var plan : List.of(draft, draft.litColumns(java.util.Set.of()))) {
                var structural = center(plan).stream()
                        .filter(i -> plan.blocks().get(i).role() != Blueprint.Role.LIGHT).toList();
                assertEquals(4, structural.size());
                var restored = GalleryEntrance.paid(entry(plan, structural));
                assertNotNull(restored);
                assertTrue(restored.receipts().contains(plan.door()));
                assertTrue(restored.receipts().stream().noneMatch(b -> b.role() == Blueprint.Role.LIGHT));
                for (var missing : structural) {
                    var broken = new ArrayList<>(center(plan));
                    broken.remove(missing);
                    assertNull(GalleryEntrance.paid(entry(plan, broken)));
                }
            }
        }
    }

    private static GalleryEntrance.Candidate candidate(String name, int hp, int empty, int logs,
                                                       boolean free, int distance, int torches) {
        var pack = new ArrayList<CraftPlan.Stack>();
        for (int i = 0; i < empty; i++) pack.add(CraftPlan.Stack.EMPTY);
        if (torches > 0) pack.add(new CraftPlan.Stack("torch", torches));
        if (logs > 0) pack.add(new CraftPlan.Stack("birch_log", logs));
        return new GalleryEntrance.Candidate(new Agent(name, name), hp, 16, distance * distance, 0, free, pack);
    }

    private static final List<String> NAMES = List.of("Artemis", "Hades", "Demeter");

    @Test void keepTheInteriorLightEvenWhenVerandaSuppliesAreLost() {
        var house = Blueprint.house("rustic", 11, 7, "oak", 0);
        var centerOnly = house.litColumns(java.util.Set.of(5));
        assertNotNull(GalleryEntrance.paid(entry(centerOnly, center(centerOnly))));
        var roster = List.of(candidate("Artemis", 20, 36, 0, true, 20, 0),
                candidate("Hades", 18, 0, 2, true, 31, 3), candidate("Demeter", 8, 5, 14, true, 20, 0),
                candidate("Ares", 20, 19, 4, true, 35, 0), candidate("Apollo", 20, 19, 8, true, 36, 0));
        assertEquals(List.of("Artemis", "Apollo", "Ares"), GalleryEntrance.select(NAMES, roster)
                .stream().map(Agent::alias).toList());
    }

    @Test void carpenterWithFinishedWingCanActAsForemanDuringRecovery() {
        var crew = new Roster(NAMES.stream().map(name -> new Agent(name, name)).toList());
        var free = List.of(candidate("Hades", 18, 8, 4, true, 8, 1),
                candidate("Demeter", 18, 8, 34, true, 8, 0));
        assertTrue(GalleryEntrance.recruit(NAMES, free, 0, 1, crew).isEmpty());
        assertEquals(List.of("Hades", "Artemis", "Demeter"),
                GalleryEntrance.recruit(NAMES, free, 300, 1, crew).stream().map(Agent::alias).toList());
        assertTrue(GalleryEntrance.recruit(NAMES, free, 300, 0, crew).isEmpty());
    }

    @Test void keepEligibleOriginalsAndDoNotPreemptPersonalWork() {
        var foreman = candidate("Artemis", 7, 2, 22, true, 24, 2);
        var west = candidate("Hades", 9, 4, 1, true, 24, 0);
        var east = candidate("Demeter", 10, 18, 13, true, 24, 0);
        var spare = candidate("Poseidon", 20, 17, 64, true, 16, 2);
        assertEquals(NAMES, GalleryEntrance.select(NAMES, List.of(foreman, west, east, spare))
                .stream().map(Agent::alias).toList());
        assertTrue(GalleryEntrance.select(NAMES, List.of(foreman, east, spare)).isEmpty());
        assertEquals(NAMES, GalleryEntrance.select(NAMES, List.of(foreman, east), 0, west.agent())
                .stream().map(Agent::alias).toList());
        assertEquals(List.of("Poseidon", "Hades", "Demeter"),
                GalleryEntrance.select(NAMES, List.of(east, spare), 300, west.agent())
                        .stream().map(Agent::alias).toList());
        assertEquals(List.of("Artemis","Poseidon","Demeter"),
                GalleryEntrance.select(NAMES, List.of(foreman, east, spare), 300).stream().map(Agent::alias).toList());
        assertTrue(GalleryEntrance.select(NAMES, List.of(foreman, east, spare,
                candidate("Hades", 9, 4, 1, false, 24, 0))).isEmpty());
    }

    @Test void aDeepCrewMemberCanWalkOutWhileTheSurfaceCrewResumes() {
        var deep = candidate("Artemis", 19, 20, 4, true, 35, 2);
        var options = List.of(new GalleryEntrance.Candidate(deep.agent(), 19, 16, deep.distance(), -34, true, deep.pack()),
                candidate("Hades", 19, 8, 8, true, 21, 0), candidate("Demeter", 19, 8, 12, true, 20, 0),
                candidate("Atlas", 20, 0, 2, true, 4, 3), candidate("Hermes", 20, 8, 2, true, 20, 0));
        assertEquals(List.of("Hermes", "Hades", "Demeter"), GalleryEntrance.select(NAMES, options)
                .stream().map(Agent::alias).toList());
    }

    @Test void delayedReliefForBusyOrAbsentOriginalsNeedsAFreeStandIn() {
        var foreman = candidate("Artemis", 7, 2, 0, true, 24, 2);
        var west = candidate("Hades", 17, 4, 30, false, 24, 0);
        var east = candidate("Demeter", 10, 18, 13, true, 24, 0);
        var spare = candidate("Poseidon", 20, 17, 12, true, 16, 2);
        var busy = candidate("Atlas", 20, 18, 64, false, 1, 3);
        var roster = List.of(foreman, west, east, spare, busy);
        assertTrue(GalleryEntrance.select(NAMES, roster, 299).isEmpty());
        assertEquals(List.of("Artemis", "Poseidon", "Demeter"), GalleryEntrance.select(NAMES, roster, 300)
                .stream().map(Agent::alias).toList());
        assertEquals(List.of("Artemis", "Poseidon", "Demeter"),
                GalleryEntrance.select(NAMES, List.of(foreman, east, spare, busy), 900)
                        .stream().map(Agent::alias).toList());
        assertTrue(GalleryEntrance.select(NAMES, List.of(foreman, west, east, busy), 900).isEmpty());
    }

    @Test void replaceOnlyAtRiskRolesWithDistinctEquippedResidents() {
        var original = List.of(candidate("Artemis", 6, 2, 22, false, 24, 2),
                candidate("Hades", 20, 3, 1, false, 24, 0), candidate("Demeter", 8, 18, 13, true, 24, 0));
        var roster = new ArrayList<>(original);
        roster.add(candidate("Poseidon", 20, 17, 16, true, 35, 2));
        roster.add(candidate("Atlas", 20, 18, 64, true, 65, 3));
        roster.add(candidate("Hermes", 20, 18, 64, false, 1, 3));
        roster.add(candidate("Apollo", 20, 15, 2, true, 22, 0));
        assertTrue(GalleryEntrance.select(NAMES, roster).isEmpty());
        roster.add(candidate("Ares", 20, 22, 18, true, 64, 1));
        assertEquals(List.of("Poseidon", "Ares", "Apollo"), GalleryEntrance.select(NAMES, roster)
                .stream().map(Agent::alias).toList());
    }

    @Test void rejectExtraPlacementsLookalikeCountsAndCommissionedRoofs() {
        var plan = Blueprint.house("rustic", 11, 7, "oak", 1);
        var paid = center(plan);
        var untouched = plan.blocks().stream().map(plan.blocks()::indexOf)
                .filter(i -> !paid.contains(i)).findFirst().orElseThrow();
        var extra = new ArrayList<>(paid);
        extra.add(untouched);
        assertNull(GalleryEntrance.paid(entry(plan, extra)));
        for (var index : paid) {
            var wrong = new ArrayList<>(extra);
            wrong.remove(index);
            assertNull(GalleryEntrance.paid(entry(plan, wrong)));
        }
        var layout = new BuildLayout(plan, false);
        var stone = layout.stonework(GalleryRoof.intent(layout, "cobblestone", true));
        assertNull(GalleryEntrance.paid(entry(stone, center(stone))));
        assertNull(GalleryEntrance.paid(entry(plan, paid.stream().filter(i -> !plan.blocks().get(i).equals(plan.door())).toList())));
        assertNull(GalleryEntrance.paid(null));
    }

    @Test void unpaidStudioMasonryCanBeRepricedOnlyWhileItRemainsUnplaced() {
        for (int rotation = 0; rotation < 4; rotation++) {
            var plan = Blueprint.house("tide", 11, 7, "oak", rotation);
            var paid = center(plan);
            assertNotNull(GalleryEntrance.paid(new ProjectJournal.Entry(1, "Tide house", "halted", -21, 91, 38,
                    plan.width(), plan.depth(), NAMES, plan.blocks(), paid)));
            var more = new ArrayList<>(paid);
            var masonry = plan.blocks().stream().filter(b -> StudioMasonry.material(b.item())).findFirst().orElseThrow();
            more.add(plan.blocks().indexOf(masonry));
            assertNull(GalleryEntrance.paid(new ProjectJournal.Entry(1, "Tide house", "halted", -21, 91, 38,
                    plan.width(), plan.depth(), NAMES, plan.blocks(), more)));
        }
    }
}
