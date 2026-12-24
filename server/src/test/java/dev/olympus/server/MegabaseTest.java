package dev.olympus.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The schedule of a large base with crews that lay one block a second each. */
class MegabaseTest {
    private static final class Crew implements Megabase.Work {
        final String name;
        final int total;
        int laid;
        boolean stuck, paused, gone;
        /** All blocks stand, but a step is still there that nobody can reach. */
        boolean littered;
        Crew(String name, int total, int laid) { this.name = name; this.total = total; this.laid = laid; }
        @Override public boolean active() { return !paused && !gone && laid < total; }
        @Override public boolean built() { return !paused && !littered && laid == total; }
        @Override public int verified() { return laid; }
        @Override public int total() { return total; }
        @Override public int groundwork() { return 0; }
        @Override public String trouble() { return littered && laid == total ? "cannot get at 1 leftover block at 3, 70, -20" : stuck ? "waiting to retry sourcing quartz_block x4" : null; }
        @Override public List<String> crew() { return List.of("Atlas"); }
        @Override public int containers() { return name.equals("Store") ? 8 : name.equals("Keep") ? 1 : 0; }
        @Override public Map<String, Integer> due() { return Map.of("stone_bricks", total - laid); }
        @Override public void pause() { paused = true; }
    }

    private static final class World implements Megabase.Host {
        final MegabasePlan plan;
        final Map<String, Crew> crews = new HashMap<>();
        final Map<String, Integer> receipts = new HashMap<>();
        final List<String> opened = new ArrayList<>(), finished = new ArrayList<>(), told = new ArrayList<>();
        final Set<String> stuck = new HashSet<>(), refused = new HashSet<>(), littered = new HashSet<>();
        MegabaseStore.Base saved;
        final Map<String, int[]> terraces = new HashMap<>();
        final List<String> walks = new ArrayList<>();
        DistrictLayout.Chart ground = (x, z) -> 64;
        int now, hands = 25, most;
        boolean complete;
        World(MegabasePlan plan) { this.plan = plan; }
        private List<Crew> working() { return crews.values().stream().filter(Crew::active).toList(); }
        void run(Megabase base, int seconds) {
            for (int i = 0; i < seconds; i++) {
                now += 20;
                for (var c : working()) if (!c.stuck) c.laid++;
                base.tick();
                most = Math.max(most, working().size());
            }
        }
        @Override public int now() { return now; }
        @Override public int hands() { return hands; }
        @Override public int free() { return hands - 3 * working().size(); }
        @Override public CompletableFuture<MegabaseLoader.Outline> outline(MegabaseStore.Base base) {
            var bills = new ArrayList<Map<String, Integer>>();
            var floors = new ArrayList<Map<String, Integer>>();
            var targets = new ArrayList<Integer>();
            for (int i = 0; i < plan.sections.size(); i++) {
                var counts = new int[plan.model.palette().size()];
                plan.count(i, true, plan.model.cells(), counts);
                floors.add(Map.of("stone_bricks", java.util.stream.IntStream.range(0, counts.length)
                        .filter(c -> !plan.model.palette().get(c).equals("minecraft:air")).map(c -> counts[c]).sum()));
                targets.add(plan.blocks(i)); bills.add(Map.of("stone_bricks", plan.blocks(i))); }
            return CompletableFuture.completedFuture(new MegabaseLoader.Outline(plan, targets, bills, floors, "0123456789abcdef"));
        }
        @Override public CompletableFuture<MegabaseLoader.Job> prepare(MegabaseStore.Base base, MegabasePlan.Step step, boolean floor, int[] drop) {
            if (drop != null) terraces.put(plan.sections.get(step.section()).name(), drop);
            return CompletableFuture.completedFuture(new MegabaseLoader.Job(step, null, new java.util.BitSet(), 0));
        }
        @Override public DistrictLayout.Chart ground() { return ground; }
        @Override public boolean look(MegabaseStore.Base base, MegabasePlan.Section s) { walks.add(s.name()); return true; }
        @Override public Megabase.Work open(MegabaseStore.Base base, MegabasePlan.Section s, MegabaseLoader.Job job) {
            String name = (job.step().ground() ? "floor of " : "") + s.name();
            opened.add(name);
            if (refused.contains(name)) throw new IllegalStateException("The site overlaps a protected area");
            for (var o : crews.entrySet()) if (o.getValue().active()) assertFalse(o.getKey().endsWith(s.name()), "two crews at " + s.name());
            int total = job.step().ground() ? s.width() * s.depth() : plan.blocks(plan.sections.indexOf(s));
            // Whoever comes for the walls finds the floor of the first crew.
            var floor = crews.get("floor of " + name);
            var crew = new Crew(name, total, receipts.getOrDefault(name, floor == null ? 0 : floor.laid));
            crew.stuck = stuck.contains(name);
            crew.littered = littered.contains(name);
            crews.put(name, crew);
            return crew;
        }
        @Override public void save(MegabaseStore.Base base) {
            for (int i = 0; i < plan.sections.size(); i++)
                if (base.sections().get(i).done() && !finished.contains(plan.sections.get(i).name())) finished.add(plan.sections.get(i).name());
            complete = base.complete();
            saved = base;
        }
        @Override public void tell(MegabaseStore.Base base, String message, String status) { told.add(message); }
        @Override public int laid(MegabaseStore.Base base, MegabasePlan.Section s, int index) { return receipts.getOrDefault(s.name(), 0); }
        @Override public void aside(MegabaseStore.Base base, int section, String why) {}
        @Override public Map<String, Integer> stock(MegabaseStore.Base base) { return Map.of("stone_bricks", 64); }
    }

    private static final String SECTIONS = "[" + String.join(",",
            MegabasePlanTest.row("Keep", "keep", 3, 0, 0, 0, 10, 8, 10, ""), MegabasePlanTest.row("West tower", "tower", 3, 20, 0, 0, 6, 12, 6, ""),
            MegabasePlanTest.row("East tower", "tower", 3, 40, 0, 0, 6, 12, 6, ""), MegabasePlanTest.row("Bridge", "bridge", 4, 26, 6, 2, 14, 1, 2, ""),
            MegabasePlanTest.row("Store", "storage", 2, 0, 0, 20, 8, 5, 8, ""), MegabasePlanTest.row("Garden", "garden", 7, 20, 0, 20, 10, 2, 10, "")) + "]";

    private static MegabasePlan plan() {
        return MegabasePlan.of(MegabasePlanTest.model(50, 12, 32, SECTIONS, new int[]{0, 0, 0, 10, 5, 10}, new int[]{20, 0, 0, 6, 9, 6},
                new int[]{40, 0, 0, 6, 9, 6}, new int[]{26, 6, 2, 14, 1, 2}, new int[]{0, 0, 20, 8, 4, 8}, new int[]{20, 0, 20, 10, 1, 10}));
    }

    private static MegabaseStore.Base record(MegabasePlan plan) {
        return new MegabaseStore.Base("Castle.schem", "0123456789abcdef", 100, 64, -30, 50, 12, 32, true, false, -1, Map.of(),
                Collections.nCopies(plan.sections.size(), MegabaseStore.Progress.NEW));
    }

    @Test void buildsEverySectionInOrderWithSeveralCrews() {
        var world = new World(plan());
        var base = new Megabase(record(world.plan), world);
        world.run(base, 2000);
        assertTrue(world.complete);
        assertTrue(world.saved.complete());
        assertFalse(world.saved.running());
        assertEquals(6, world.finished.size());
        assertEquals("floor of Store", world.opened.getFirst());
        assertTrue(world.opened.indexOf("floor of Keep") < world.opened.indexOf("Keep"));
        assertTrue(world.opened.indexOf("Bridge") > world.opened.indexOf("West tower"));
        assertTrue(world.finished.indexOf("Bridge") > Math.max(world.finished.indexOf("West tower"), world.finished.indexOf("East tower")));
        assertEquals(4, world.saved.depot());
        assertEquals("Finished. The crew keeps its material in the chests here", base.view().sections().get(4).detail());
        assertTrue(world.most > 2 && world.most <= Megabase.MOST, "crews at once: " + world.most);
        assertEquals(10, world.opened.size());
    }

    @Test void aSmallCrewWorksAtOneSectionAtATime() {
        var world = new World(plan());
        world.hands = 5;
        world.run(new Megabase(record(world.plan), world), 3000);
        assertTrue(world.complete);
        assertEquals(1, world.most);
        assertEquals("Store", world.finished.getFirst());
        assertEquals("Garden", world.finished.getLast());
    }

    @Test void aSectionThatGetsNowhereNeverHoldsUpTheRest() {
        var world = new World(plan());
        world.stuck.add("Keep");
        world.refused.add("floor of East tower");
        var base = new Megabase(record(world.plan), world);
        world.run(base, 2500);
        assertFalse(world.complete);
        assertEquals(Set.of("Store", "West tower", "Garden"), new HashSet<>(world.finished));
        var rows = base.view().sections();
        assertEquals("blocked", rows.get(2).status());
        assertTrue(rows.get(2).detail().startsWith("The site overlaps a protected area. The crew tries again"), rows.get(2).detail());
        assertEquals("Waits until East tower stands", rows.get(3).detail());
        assertEquals("waiting", rows.get(3).status());
        assertTrue(base.report().contains("3 of 6 sections stand"), base.report());
        // Once the reason is gone the base finishes without another word from the owner.
        world.stuck.clear();
        world.refused.clear();
        world.crews.values().forEach(c -> c.stuck = false);
        world.run(base, 3000);
        assertTrue(world.complete, base.report());
    }

    @Test void aLeftoverStepIsReportedAndDoesNotKeepTheBaseOpen() {
        var world = new World(plan());
        world.littered.addAll(Set.of("floor of Keep", "West tower"));
        var base = new Megabase(record(world.plan), world);
        world.run(base, 4000);
        assertTrue(world.complete, base.report());
        // The next job at the keep takes the step away. The tower has three crews before the owner hears of it.
        assertEquals(1, Collections.frequency(world.opened, "floor of Keep"));
        assertEquals(3, Collections.frequency(world.opened, "West tower"));
        assertTrue(world.told.stream().anyMatch(m -> m.startsWith("West tower is finished, but the crew cannot get at 1 leftover block")), world.told.toString());
        assertEquals("Finished, but the crew cannot get at 1 leftover block at 3, 70, -20", base.view().sections().get(1).detail());
    }

    @Test void aStopWinsAndLastsBeyondARestart() {
        var world = new World(plan());
        var base = new Megabase(record(world.plan), world);
        world.run(base, 100);
        base.stop();
        assertTrue(world.crews.values().stream().noneMatch(Crew::active));
        int opened = world.opened.size();
        world.run(base, 500);
        assertEquals(opened, world.opened.size());
        assertEquals("paused", base.view().status());
        var again = new Megabase(world.saved, world);
        world.run(again, 500);
        assertEquals(opened, world.opened.size());
        again.start();
        world.run(again, 2500);
        assertTrue(world.complete);
    }

    @Test void afterARestartTheSameSectionsGoOnFirst() {
        var world = new World(plan());
        world.hands = 8;
        var base = new Megabase(record(world.plan), world);
        world.run(base, 330);
        var at = world.crews.entrySet().stream().filter(e -> e.getValue().active()).map(Map.Entry::getKey).toList();
        assertEquals(2, at.size());
        base.close();
        assertTrue(world.saved.running());
        for (var c : world.crews.values()) world.receipts.put(c.name, c.laid);
        int before = world.opened.size();
        var again = new Megabase(world.saved, world);
        world.run(again, 10);
        assertEquals(new HashSet<>(at), new HashSet<>(world.opened.subList(before, world.opened.size())));
        world.run(again, 2500);
        assertTrue(world.complete);
    }

    @Test void theOwnerMovesHoldsAndReleasesSections() {
        var world = new World(plan());
        world.hands = 5;
        var base = new Megabase(record(world.plan), world);
        world.run(base, 5);
        base.stop(0);
        base.first(2);
        assertEquals("paused", base.view().sections().getFirst().status());
        assertEquals("You stopped this section", base.view().sections().getFirst().detail());
        world.run(base, 2500);
        // The crew at the store leaves for it and comes back.
        assertEquals(List.of("East tower", "Store"), world.finished.subList(0, 2));
        assertFalse(world.finished.contains("Keep"));
        assertFalse(world.complete);
        assertThrows(IllegalStateException.class, () -> base.stop(2));
        assertThrows(IllegalArgumentException.class, () -> base.first(99));
        base.start(0);
        world.run(base, 1000);
        assertTrue(world.complete);
    }

    @Test void looksAtUnknownGroundAndBuildsTerraces() {
        var world = new World(plan());
        // The keep stands on a slope, the west tower over an abyss, the garden in a lake, and nobody has seen the east tower.
        world.ground = (x, z) -> {
            int dx = x - 100, dz = z + 30;
            if (dx < 10 && dz < 10) return 64 - dx / 2 - 1;
            if (dx >= 20 && dx < 26 && dz < 6) return 40;
            if (dx >= 40 && dz < 10) return DistrictLayout.UNKNOWN;
            return dx >= 20 && dx < 30 && dz >= 20 && dz < 30 ? DistrictLayout.WATER : 64;
        };
        var base = new Megabase(record(world.plan), world);
        world.run(base, 40);
        assertEquals(Set.of("East tower"), new HashSet<>(world.walks));
        assertEquals("surveying", base.view().sections().get(2).status());
        world.run(base, 2500);
        assertEquals(Set.of("Keep"), world.terraces.keySet());
        assertEquals(5, world.terraces.get("Keep")[9]);
        assertEquals(Set.of("Keep", "Store", "East tower"), new HashSet<>(world.finished));
        assertTrue(base.view().sections().get(1).detail().startsWith("The ground falls away 24 blocks there"));
        assertTrue(base.view().sections().get(5).detail().startsWith("Most of it would stand in open water"));
        // Three walks to the tower, then the crew goes there and sees for itself.
        assertEquals(3, world.walks.size());
    }

    /** A field of 200 by 200 that nobody has seen, beside a small store on known ground. */
    private static MegabasePlan wide() {
        return MegabasePlan.of(MegabasePlanTest.model(230, 5, 200, "[" + MegabasePlanTest.row("Store", "storage", 2, 0, 0, 0, 8, 5, 8, "") + ","
                + MegabasePlanTest.row("Field", "garden", 7, 30, 0, 0, 200, 1, 200, "") + "]", new int[]{0, 0, 0, 8, 4, 8}, new int[]{30, 0, 0, 200, 1, 200}));
    }

    private static MegabaseStore.Base wideRecord(MegabasePlan plan) {
        return new MegabaseStore.Base("Field.schem", "0123456789abcdef", 100, 64, -30, 230, 5, 200, true, false, -1, Map.of(),
                Collections.nCopies(plan.sections.size(), MegabaseStore.Progress.NEW));
    }

    @Test void aWideFieldIsReadInSlicesAndHoldsNobodyUp() {
        var world = new World(wide());
        var looks = new int[1];
        world.ground = (x, z) -> {
            looks[0]++;
            return x < 125 ? 64 : DistrictLayout.UNKNOWN;
        };
        var base = new Megabase(wideRecord(world.plan), world);
        int most = 0, sum = 0;
        for (int i = 0; i < 60; i++) {
            looks[0] = 0;
            world.run(base, 1);
            most = Math.max(most, looks[0]);
            sum += looks[0];
        }
        assertTrue(most <= Megabase.COLUMNS + 48, "looks at the map in one tick: " + most);
        assertTrue(sum > 200 * 200, "the field was read: " + sum);
        assertEquals(List.of("Field"), world.walks);
        assertTrue(world.opened.contains("floor of Store") || world.opened.contains("Store"), "opened " + world.opened);
    }

    @Test void aStoppedSurveyStartsAgainOnTheGroundAsItIsThen() {
        var world = new World(wide());
        world.ground = (x, z) -> 50;
        var base = new Megabase(wideRecord(world.plan), world);
        world.run(base, 4);
        assertTrue(world.opened.stream().noneMatch(o -> o.endsWith("Field")), "still reading the field: " + world.opened);
        base.stop();
        world.run(base, 5);
        // Somebody filled the hollow while nobody was building.
        world.ground = (x, z) -> 64;
        base.start();
        world.run(base, 60_000);
        assertTrue(world.terraces.isEmpty(), "terraces " + world.terraces.keySet());
        assertTrue(world.complete, "finished " + world.finished);
    }

    @Test void aTerraceHasStoneOutsideAndEarthInside() {
        var plan = plan();
        var floor = plan.cut(plan.steps.stream().filter(s -> s.ground() && plan.sections.get(s.section()).name().equals("Keep")).findFirst().orElseThrow());
        var drop = new int[100];
        for (int z = 0; z < 10; z++) for (int x = 0; x < 10; x++) drop[z * 10 + x] = x / 2;
        var model = MegabasePlan.onTerrace(floor, drop);
        assertEquals(floor.height() + 4, model.height());
        java.util.function.IntBinaryOperator column = (x, d) -> model.cells()[model.index(x, 4 - d, 5)];
        assertEquals("minecraft:dirt", model.palette().get(column.applyAsInt(8, 1)));
        assertEquals("minecraft:cobblestone", model.palette().get(column.applyAsInt(9, 1)));
        assertEquals("minecraft:cobblestone", model.palette().get(column.applyAsInt(2, 1)));
        assertEquals(-1, column.applyAsInt(1, 1));
        assertEquals(-1, column.applyAsInt(5, 3));
        assertEquals(floor.specified() + java.util.Arrays.stream(drop).sum(), model.specified());
        assertThrows(IllegalArgumentException.class, () -> MegabasePlan.onTerrace(floor, new int[100]));
        java.util.Arrays.fill(drop, 13);
        assertThrows(IllegalArgumentException.class, () -> MegabasePlan.onTerrace(floor, drop));
    }

    @Test void showsOneBillForTheWholeBase() {
        var world = new World(plan());
        var base = new Megabase(record(world.plan), world);
        base.tick();
        base.tick();
        base.tick();
        int all = 0;
        for (int i = 0; i < world.plan.sections.size(); i++) all += world.plan.blocks(i);
        assertEquals(List.of(new Megabase.Need("stone_bricks", all, 64)), base.view().materials());
        // A floor that lies already is not asked for a second time by the crew that comes for the walls.
        for (int i = 0; i < 300 && !world.complete; i++) {
            world.run(base, 1);
            int laid = world.crews.values().stream().filter(c -> !c.name.startsWith("floor of ") || !world.crews.containsKey(c.name.substring(9))).mapToInt(c -> c.laid).sum();
            if (base.view().status().equals("building")) assertEquals(all - laid, base.view().materials().getFirst().needed(), "tick " + i);
        }
        assertTrue(base.view().materials().getFirst().needed() < all);
    }

    @Test void keepsItsRecordAcrossRestartsAndRefusesDamage(@TempDir Path dir) throws Exception {
        var file = dir.resolve("olympus-megabases.json");
        var base = record(plan()).with(1, MegabaseStore.Progress.NEW.failed("needs quartz")).with(2, MegabaseStore.Progress.NEW.step(2)).depot(2);
        try (var store = new MegabaseStore(file)) {
            store.record(record(plan()));
            store.record(base);
            assertEquals(1, store.bases().size());
        }
        try (var store = new MegabaseStore(file)) {
            assertEquals(base, store.find("0123456789abcdef", 100, 64, -30));
            for (int i = 1; i < MegabaseStore.MAX_BASES; i++)
                store.record(new MegabaseStore.Base("B" + i + ".schem", "0123456789abcdef", i, 64, 0, 5, 5, 5, false, i == 3, -1, Map.of(), List.of(MegabaseStore.Progress.NEW)));
            store.record(new MegabaseStore.Base("C.schem", "0123456789abcdef", 50, 64, 0, 5, 5, 5, true, false, -1, Map.of(), List.of(MegabaseStore.Progress.NEW)));
            assertEquals(8, store.bases().size());
            assertTrue(store.bases().stream().noneMatch(MegabaseStore.Base::complete));
            assertThrows(IllegalStateException.class, () -> store.record(new MegabaseStore.Base("D.schem", "0123456789abcdef", 51, 64, 0, 5, 5, 5,
                    true, false, -1, Map.of(), List.of(MegabaseStore.Progress.NEW))));
        }
        Files.writeString(file, "{\"version\":1,\"bases\":[{\"file\":\"../x.schem\"}]}");
        assertThrows(IllegalStateException.class, () -> new MegabaseStore(file));
    }
}
