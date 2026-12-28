package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class FieldNotesTest {
    @Test void oldFieldsStillRequireWaterAndTerracesKeepTheirLayout(@TempDir Path root) throws Exception {
        var plants = java.util.stream.IntStream.range(0,6)
                .mapToObj(i -> new FieldNotes.Point(i<3 ? -1 : 1,104,i%3-1)).toList();
        var notes = new FieldNotes(1,List.of(),List.of(),0,false,0,null,0,plants);
        var file = root.resolve("field.json");
        var id = new Agent("Demeter","Demeter").id();
        var writer = new LiveSnapshotWriter<Map<UUID,FieldNotes>>(file);
        writer.finish(Map.of(id, notes.withRainBed()));
        assertEquals(notes.withRainBed(), FieldNotes.read(file).get(id));
        Files.writeString(file,Files.readString(file).replaceFirst(",\\s*\"rainFed\"\\s*:\\s*true",""));
        assertEquals(notes, FieldNotes.read(file).get(id));
        assertThrows(IllegalArgumentException.class,() -> new FieldNotes(1,List.of(),List.of(),0,false,0,
                null,0,plants.subList(0,5)).withRainBed());
        assertEquals(9,GardenLayout.RAIN_BED.size());
        assertTrue(GardenLayout.RAIN_BED.containsAll(GardenLayout.ROWS));
    }
    private static final FieldNotes.Point A = new FieldNotes.Point(12, 30, -66);
    private static final FieldNotes.Point B = new FieldNotes.Point(12, 29, -65);
    private static final FieldNotes.Point C = new FieldNotes.Point(12, 29, -4);

    @Test void keepsTheStonesInTheStair(@TempDir Path root) throws Exception {
        var file = root.resolve("field.json");
        var id = new Agent("Hades", "Hades").id();
        var stones = List.of(new LaidStone(12, 30, -66, "cobblestone"), new LaidStone(12, 31, -65, "dirt"));
        var trip = new FieldNotes(1, List.of(A, B), List.of(), 0, true, 0, null, 0, List.of());
        new LiveSnapshotWriter<Map<UUID, FieldNotes>>(file).finish(Map.of(id, trip.withStones(stones)));
        assertEquals(stones, FieldNotes.read(file).get(id).laid());
        Files.writeString(file, Files.readString(file).replace("12 31 -65 dirt", "12 31 dirt"));
        assertEquals(stones.subList(0, 1), FieldNotes.read(file).get(id).laid(), "the other one stays shut");
    }

    @Test void aStoneThatNobodyCanReadIsUnknown() {
        var bad = java.util.Arrays.asList("12 30 -66 cobblestone", null, "", "12 30 cobblestone", "12 400 -66 dirt", "99999999 30 -66 dirt", "12 30 -66 Dirt!", "1 2 3 dirt 4");
        var notes = new FieldNotes(1, List.of(A), List.of(), 0, true, 0, null, 0, List.of(), false, bad);
        assertEquals(List.of(new LaidStone(12, 30, -66, "cobblestone")), notes.laid());
        assertEquals(List.of(), new FieldNotes(1, List.of(A), List.of(), 0, true, 0, null, 0, List.of(), false, null).laid(), "notes from before");
    }

    @Test void theOldestStonesGoFirst() {
        var many = java.util.stream.IntStream.range(0, LaidStone.MOST + 5).mapToObj(i -> new LaidStone(i, 30, 0, "cobblestone")).toList();
        var kept = new FieldNotes(1, List.of(A), List.of(), 0, true, 0, null, 0, List.of()).withStones(many).laid();
        assertEquals(LaidStone.MOST, kept.size());
        assertEquals(many.getLast(), kept.getLast());
        assertEquals(many.get(5), kept.getFirst());
    }

    @Test void interruptedAscentSplitsOnlyAUniqueStraightStair() {
        var from = new FieldNotes.Point(-380, -36, -405);
        assertEquals(new FieldNotes.Point(-380, -35, -404), from.middleStair(new FieldNotes.Point(-380, -34, -403)));
        assertEquals(new FieldNotes.Point(-381, -35, -405), from.middleStair(new FieldNotes.Point(-382, -34, -405)));
        assertNull(from.middleStair(new FieldNotes.Point(-381, -34, -406)));
        assertNull(from.middleStair(new FieldNotes.Point(-380, -33, -403)));
        assertNull(from.middleStair(new FieldNotes.Point(-380, -38, -403)));
        assertNull(from.middleStair(new FieldNotes.Point(-380, -34, -405)));
    }

    @Test void straightReturnBypassWouldRepeatTheFailedTread() {
        var feet = new FieldNotes.Point(23, -13, 147);
        var failed = new FieldNotes.Point(23, -12, 146);
        assertEquals(failed, feet.middleStair(new FieldNotes.Point(23, -11, 145)));
        assertNotEquals(failed, feet.middleStair(new FieldNotes.Point(24, -11, 146)));
    }

    @Test void storesOnlyOwnerObservationsOnCleanShutdown(@TempDir Path root) {
        var file = root.resolve("field.json");
        var id = new Agent("Hephaestus", "Smith").id();
        assertTrue(FieldNotes.read(file).isEmpty());
        var trip = new FieldNotes(1, List.of(A, B), List.of(new FieldNotes.Exit(B, 2)), 1, true, 1, A, 2, List.of(C));
        var writer = new LiveSnapshotWriter<Map<UUID, FieldNotes>>(file);
        writer.finish(Map.of(id, trip));
        var loaded = FieldNotes.read(file);
        assertEquals(trip, loaded.get(new Agent("Hephaestus", "Another").id()));
        assertNull(loaded.get(new Agent("Hades", "Smith").id()));
    }

    @Test void aDistantReturnRequiresAnExactWitnessedStep() {
        var end = new FieldNotes.Point(12, 28, -63);
        var far = new FieldNotes.Point(12, 27, -61);
        var trip = new FieldNotes(1, List.of(A, B, end, far), List.of(), 0, true, 0, null, 0, List.of());
        assertEquals(List.of(A, B), trip.pathFrom(B));
        assertEquals(trip.path(), trip.pathFrom(end));
        assertTrue(trip.pathFrom(new FieldNotes.Point(13, 29, -65)).isEmpty());
        assertTrue(trip.pathFrom(C).isEmpty());
    }

    @Test void rejectsDiscontinuousPathOrExcessiveStorage() {
        assertThrows(IllegalArgumentException.class, () -> new FieldNotes.Exit(A, 4));
        assertThrows(IllegalArgumentException.class, () -> new FieldNotes.Point(30_000_000, 64, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new FieldNotes(1, List.of(A, C), List.of(), 0, false, 0, null, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new FieldNotes(1, List.of(A), List.of(), 0, true, 0, null, 0, List.of(A, B, C, A)));
        assertThrows(IllegalArgumentException.class, () ->
                new FieldNotes(1, java.util.Collections.nCopies(FieldNotes.TRAIL_LIMIT + 1, A), List.of(), 0, true, 0, null, 0, List.of()));
    }

    @Test void aLongBranchRetainsTheEntranceAfterReload(@TempDir Path root) {
        var steps = java.util.stream.IntStream.range(0, FieldNotes.TRAIL_LIMIT)
                .mapToObj(i -> new FieldNotes.Point(170 - i, -58, 120)).toList();
        var notes = new FieldNotes(1, steps, List.of(), 0, true, 0, null, 0, List.of());
        var id = new Agent("Orion", "Orion").id();
        var file = root.resolve("field.json");
        new LiveSnapshotWriter<Map<UUID, FieldNotes>>(file).finish(Map.of(id, notes));
        assertEquals(steps, FieldNotes.read(file).get(id).pathFrom(steps.getLast()));
    }

    @Test void rejectsForeignIdentityAndLeavesRecordsAlone(@TempDir Path root) throws Exception {
        var file = root.resolve("field.json");
        var writer = new LiveSnapshotWriter<Map<UUID, FieldNotes>>(file);
        writer.finish(Map.of(UUID.randomUUID(), new FieldNotes(1, List.of(A), List.of(), 0, false, 0, null, 0, List.of())));
        String content = Files.readString(file);
        assertThrows(IllegalStateException.class, () -> FieldNotes.read(file));
        assertEquals(content, Files.readString(file));
    }
}
