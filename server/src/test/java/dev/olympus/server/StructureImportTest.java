package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.olympus.server.StructureFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class StructureImportTest {
    @TempDir Path dir;

    private Path file(String ext, byte[] data) throws IOException {
        return Files.write(dir.resolve("sample." + ext), data);
    }

    private static void checkShelter(Path path) throws IOException {
        Blueprint expected = Blueprint.starter("oak");
        Blueprint actual = StructureImport.read(path);
        assertEquals(expected.toJson(), actual.toJson());
        assertEquals(expected.materials(), actual.materials());
        assertEquals(1, actual.materials().get("oak_door"));
        for (var b : expected.blocks()) assertEquals(expected.supports(b), actual.supports(b));
    }

    @Test void standaloneExamplesMatchStarterIncludingDoorCostAndDependencies() throws IOException {
        Path examples = dir.resolve("examples");
        StructureFixtures.main(new String[] {examples.toString()});
        for (String name : List.of("starter.nbt", "starter-v2.schem", "starter.schem", "starter.litematic")) {
            checkShelter(examples.resolve(name));
        }
        assertThrows(IOException.class, () -> StructureFixtures.main(new String[] {examples.toString()}));
        checkShelter(file("NBT", nbt("", vanilla())));
        var older = vanilla();
        older.put("DataVersion", 3465);
        older.put("palette", litematic(5).child("Regions").child("Shelter").get("BlockStatePalette"));
        checkShelter(file("nbt", nbt("", older)));
        checkShelter(file("schem", gzip(nbt("", sponge(2)))));
        for (int version : List.of(5, 6)) checkShelter(file("litematic", gzip(nbt("", litematic(version)))));
    }

    private void reject(String ext, byte[] data) throws IOException {
        Path input = file(ext, data);
        var failure = assertThrows(IOException.class, () -> StructureImport.read(input));
        assertFalse(failure.getMessage().contains("untrusted"));
    }

    private void rejectVanilla(Consumer<Tag> change) throws IOException {
        Tag data = vanilla();
        change.accept(data);
        reject("nbt", nbt("", data));
    }

    @Test void rejectsUnsupportedContentEvenWhenUnused() throws IOException {
        rejectVanilla(t -> t.put("entities", List.of(tag("id", "minecraft:zombie"))));
        rejectVanilla(t -> t.first("blocks").put("nbt", tag("Command", "untrusted")));
        rejectVanilla(t -> t.put("palettes", List.of()));
        rejectVanilla(t -> t.first("palette").put("id", "minecraft:command_block"));
        rejectVanilla(t -> t.first("palette").put("id", "untrusted:oak_planks"));
        rejectVanilla(t -> t.first("palette").put("Name", "minecraft:air"));
        rejectVanilla(t -> t.first("palette").put("properties", tag("command", "untrusted")));
        rejectVanilla(t -> t.put("DataVersion", Integer.MAX_VALUE));
        rejectVanilla(t -> t.put("DataVersion", 0));
        rejectVanilla(t -> t.put("size", List.of(3, 3, Integer.MAX_VALUE)));
        rejectVanilla(t -> t.put("size", List.of(3, 4, 3)));
        rejectVanilla(t -> t.put("size", List.of(16, 3, 16)));
        rejectVanilla(t -> t.first("blocks").put("state", -1));
        rejectVanilla(t -> t.first("blocks").put("state", 0));
        rejectVanilla(t -> t.first("blocks").put("pos", List.of(1, 0, 0)));
        rejectVanilla(t -> t.first("blocks").put("pos", List.of(0, -1, 0)));
        rejectVanilla(t -> t.first("blocks").put("pos", List.of(3, 0, 0)));
        rejectVanilla(t -> t.first("blocks").put("pos", List.of(0, 0)));
        rejectVanilla(t -> t.first("blocks").put("pos", List.of(tag(), tag(), tag())));
    }

    private void rejectSponge(Consumer<Tag> change) throws IOException {
        Tag data = sponge(3);
        change.accept(data.child("Schematic"));
        reject("schem", gzip(nbt("", data)));
    }

    @Test void rejectsMalformedSpongeAndMismatchedDoors() throws IOException {
        rejectSponge(t -> t.put("Version", 4));
        rejectSponge(t -> t.put("Offset", new int[] {1, 0, 0}));
        rejectSponge(t -> t.put("Width", (short) -1));
        rejectSponge(t -> t.put("Height", 3));
        rejectSponge(t -> t.put("Entities", List.of(tag())));
        rejectSponge(t -> t.child("Blocks").put("BlockEntities", List.of(tag())));
        rejectSponge(t -> t.child("Blocks").child("Palette").put("minecraft:oak_planks", 0));
        rejectSponge(t -> t.child("Blocks").child("Palette").put("minecraft:air", 99));
        rejectSponge(t -> t.child("Blocks").put("Data", new byte[0]));
        rejectSponge(t -> t.child("Blocks").put("Data", new byte[37]));
        for (byte[] bad : List.of(new byte[] {-128}, new byte[] {-128, 0}, new byte[] {-128, -128},
                new byte[] {-128, 1}, new byte[] {5})) {
            rejectSponge(t -> t.child("Blocks").put("Data", bad));
        }
        for (String state : List.of("minecraft:iron_door[half=lower]", "minecraft:oak_door[half=lower,open=true]",
                "minecraft:oak_door[half=lower,powered=true]", "minecraft:oak_door[half=upper,half=upper]",
                "minecraft:oak_door[half=upper,hinge=right]", "minecraft:birch_door[half=upper]")) {
            rejectSponge(t -> {
                var palette = t.child("Blocks").child("Palette");
                palette.keySet().removeIf(s -> s.contains("half=upper"));
                palette.put(state, 2);
            });
        }
        rejectSponge(t -> ((byte[]) t.child("Blocks").get("Data"))[13] = 0);
        rejectSponge(t -> ((byte[]) t.child("Blocks").get("Data"))[1] = 4);
        var old = sponge(2);
        old.put("PaletteMax", 200);
        reject("schem", gzip(nbt("Schematic", old)));
    }

    private void rejectRegion(Consumer<Tag> change) throws IOException {
        Tag data = litematic(7);
        change.accept(data.child("Regions").child("Shelter"));
        reject("litematic", gzip(nbt("", data)));
    }

    @Test void rejectsInvalidRegionsAndPackedData() throws IOException {
        var multi = litematic(7);
        multi.child("Regions").put("extra", tag());
        reject("litematic", gzip(nbt("", multi)));
        reject("litematic", gzip(nbt("", litematic(8))));
        rejectRegion(t -> t.child("Position").put("x", Integer.MAX_VALUE));
        rejectRegion(t -> t.child("Size").put("z", -4));
        rejectRegion(t -> t.put("BlockStates", new long[1]));
        rejectRegion(t -> t.put("BlockStates", new long[3]));
        rejectRegion(t -> ((long[]) t.get("BlockStates"))[0] |= 7);
        rejectRegion(t -> ((long[]) t.get("BlockStates"))[1] |= Long.MIN_VALUE);
        for (String kind : List.of("TileEntities", "Entities", "PendingBlockTicks", "PendingFluidTicks")) {
            rejectRegion(t -> t.put(kind, List.of(tag())));
        }
    }

    @Test void rejectsOversizedTruncatedAndTrailingData() throws IOException {
        var good = nbt("", vanilla());
        var zipped = gzip(good);
        reject("zip", zipped);
        reject("schem", nbt("", sponge(2)));
        reject("litematic", gzip(good));
        reject("nbt", new byte[0]);
        reject("nbt", new byte[128 * 1024 + 1]);
        reject("nbt", gzip(new byte[512 * 1024 + 1]));
        reject("nbt", Arrays.copyOf(good, good.length - 1));
        reject("nbt", Arrays.copyOf(good, good.length + 1));
        reject("nbt", Arrays.copyOf(zipped, zipped.length - 1));
        reject("nbt", Arrays.copyOf(zipped, zipped.length + 1));
        byte[] twice = Arrays.copyOf(zipped, zipped.length * 2);
        System.arraycopy(zipped, 0, twice, zipped.length, zipped.length);
        reject("nbt", twice);
        zipped[zipped.length - 8] ^= 1;
        reject("nbt", zipped);
        assertThrows(IOException.class, () -> StructureImport.read(dir.resolve("missing.nbt")));
        Path folder = Files.createDirectory(dir.resolve("folder.nbt"));
        assertThrows(IOException.class, () -> StructureImport.read(folder));
    }

    @Test void rejectsMaliciousLengthsDuplicateKeysAndDeepNesting() throws IOException {
        reject("nbt", new byte[] {10, 0, 0, 7, 0, 0, 127, -1, -1, -1});
        reject("nbt", new byte[] {10, 0, 0, 9, 0, 0, 10, -1, -1, -1, -1});
        reject("nbt", new byte[] {10, 0, 0, 3, 0, 0, 0, 0, 0, 0, 3, 0, 0, 0, 0, 0, 0, 0});
        reject("nbt", nbt("", tag("untrusted", "a".repeat(1025))));
        var deep = tag();
        for (int i = 0; i < 50; i++) deep = tag("untrusted", deep);
        reject("nbt", nbt("", deep));
    }
}
