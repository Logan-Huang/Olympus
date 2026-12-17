package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class BlueprintTest {
    @Test void starterHasTwoFreeInteriorCellsAndAFullRoof() {
        var b = Blueprint.starter("oak");
        assertEquals(3, b.width());
        assertEquals(4, b.depth());
        assertEquals(new Block(1, 0, 0, "oak_door", Role.DOOR), b.door());
        assertEquals(new Block(1, 0, 2, "torch", Role.LIGHT), b.light());
        assertEquals(18, b.blocks().stream().filter(p -> p.role() == Role.WALL).count());
        assertEquals(12, b.blocks().stream().filter(p -> p.role() == Role.ROOF).count());
        assertEquals(Map.of("oak_planks", 30, "oak_door", 1, "torch", 1), b.materials());
        assertEquals(b.door(), b.blocks().getLast());
        assertEquals(b.light(), b.blocks().getFirst());
        var unlit = Blueprint.starter("oak", false);
        assertNull(unlit.light());
        assertEquals(Map.of("oak_planks", 30, "oak_door", 1), unlit.materials());
        assertEquals(31, unlit.blocks().size());
    }

    @ParameterizedTest
    @CsvSource({"0,3,4,1,0", "1,4,3,3,1", "2,3,4,1,3", "-1,4,3,0,1", "5,4,3,3,1"})
    void quarterTurnsKeepNorthWestAnchor(int turns, int width, int depth, int x, int z) {
        var b = Blueprint.starter(3, 4, "birch", turns);
        assertEquals(width, b.width());
        assertEquals(depth, b.depth());
        assertEquals(new Block(x, 0, z, "birch_door", Role.DOOR), b.door());
        assertEquals(Blueprint.starter("birch").blocks(), b.rotate(-turns).blocks());
    }

    @ParameterizedTest
    @CsvSource({"3,4", "4,3", "5,6", "6,8", "16,16"})
    void everyElevatedBlockHasEarlierConnectedSupport(int width, int depth) {
        for (int rotation = 0; rotation < 4; rotation++) {
            var b = Blueprint.starter(width, depth, "pale_oak", rotation);
            var earlier = new HashSet<Block>();
            for (Block block : b.blocks()) {
                assertEquals(block.y() == 0, b.supports(block).isEmpty());
                for (Block support : b.supports(block)) {
                    assertTrue(earlier.contains(support));
                    assertTrue(support.role() == Role.ROOF || support.role() == Role.WALL);
                    assertEquals(1, Math.abs(block.x() - support.x()) + Math.abs(block.y() - support.y())
                            + Math.abs(block.z() - support.z()));
                }
                assertTrue(earlier.add(block));
            }
            String json = b.toJson();
            assertEquals(json, Blueprint.fromJson(json).toJson());
        }
    }

    @Test void importRecomputesSafeOrderAndNeverExposesMutableData() {
        var source = Blueprint.starter("mangrove");
        var reversed = new ArrayList<>(source.blocks());
        Collections.reverse(reversed);
        var b = new Blueprint(3, 4, reversed);
        reversed.clear();
        assertEquals(source.blocks(), b.blocks());
        assertThrows(UnsupportedOperationException.class, b.blocks()::clear);
        assertThrows(UnsupportedOperationException.class, b.materials()::clear);
        assertThrows(UnsupportedOperationException.class, () -> b.supports(b.door()).clear());
        assertEquals(b.materials(), Blueprint.fromJson(b.toJson()).materials());
    }

    @Test void rejectsMissingCellsDuplicateCoordinatesAndOccupiedDoorUpperHalf() {
        var b = Blueprint.starter("oak");
        var blocks = new ArrayList<>(b.blocks());
        Block removed = blocks.remove(blocks.size() - 2);
        assertEquals(Role.ROOF, removed.role());
        assertThrows(IllegalArgumentException.class, () -> new Blueprint(3, 4, blocks));
        blocks.add(new Block(1, 1, 0, "oak_planks", Role.WALL));
        assertThrows(IllegalArgumentException.class, () -> new Blueprint(3, 4, blocks));
        blocks.set(blocks.size() - 1, blocks.get(1));
        assertThrows(IllegalArgumentException.class, () -> new Blueprint(3, 4, blocks));
    }

    @Test void rejectsMalformedShelters() {
        var base = Blueprint.starter("oak");
        for (Block illegal : List.of(new Block(-1, 0, 1, "oak_planks", Role.WALL),
                new Block(1, 0, 1, "oak_planks", Role.WALL), new Block(0, 0, 0, "oak_door", Role.DOOR),
                new Block(1, 0, 2, "torch", Role.LIGHT), new Block(0, 0, 0, "torch", Role.LIGHT),
                new Block(1, 2, 1, "command_block", Role.ROOF), new Block(1, 0, 0, "tnt", Role.DOOR))) {
            var blocks = new ArrayList<>(base.blocks());
            blocks.add(illegal);
            assertThrows(IllegalArgumentException.class, () -> new Blueprint(3, 4, blocks));
        }
        assertThrows(IllegalArgumentException.class, () -> Blueprint.starter("unknown"));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.starter(3, 3, "oak", 0));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.starter(10_000, 4, "oak", 0));
        assertThrows(IllegalArgumentException.class, () -> Blueprint.starter(4, 2, "oak", 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "", "{}", "[[]]", "[]", "{\"version\":1}", "/* comment */{}"})
    void rejectsMalformedJson(String json) {
        assertThrows(IllegalArgumentException.class, () -> Blueprint.fromJson(json));
    }

    @Test void rejectsUnknownFieldsDuplicateKeysNonIntegerLiteralsAndActions() {
        String good = Blueprint.starter("oak").toJson();
        for (String bad : List.of(good + "{}", good + " ".repeat(BlueprintJson.MAX_BYTES),
                good.replace("\"width\":3", "\"width\":3,\"width\":3"),
                good.replace("\"version\":1", "\"version\":2"),
                good.replace("\"version\":1", "\"version\":1,\"op\":true"),
                good.replace("\"depth\":4", "\"depth\":4e0"),
                good.replace("\"width\":3", "\"width\":\"3\""),
                good.replace("\"width\":3", "\"width\":3.0"),
                good.replace("\"width\":3", "\"width\":-3"),
                good.replace("\"x\":1", "\"x\":1,\"x\":1"),
                good.replace("\"role\":\"light\"", "\"role\":\"light\",\"nbt\":{}"),
                good.replace("\"light\"", "\"command\""),
                good.replace("oak_planks", "command_block"), good.replace("torch", "/give"))) {
            assertNotEquals(good, bad);
            assertThrows(IllegalArgumentException.class, () -> Blueprint.fromJson(bad));
        }
    }
}
