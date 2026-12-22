package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SetAsideTest {
    @TempDir Path folder;

    @Test void aReplacedHouseStaysSetAsideAcrossARestart() {
        var file = folder.resolve("olympus-set-aside.json");
        try (var first = new SetAside(file)) {
            first.add(-4, 104, -23);
            first.add(10, 64, 10);
            first.remove(10, 64, 10);
        }
        try (var second = new SetAside(file)) {
            assertTrue(second.contains(-4, 104, -23));
            assertFalse(second.contains(10, 64, 10));
            second.remove(-4, 104, -23);
        }
        try (var third = new SetAside(file)) { assertFalse(third.contains(-4, 104, -23)); }
    }

    @Test void aDamagedFileStartsEmptyInsteadOfStoppingTheServer() throws Exception {
        var file = folder.resolve("olympus-set-aside.json");
        for (String text : new String[]{"", "{", "[]", "{\"version\":2,\"sites\":[\"1 2 3\"]}", "{\"version\":1,\"sites\":[null,\"x\",\"1 2\"]}"}) {
            Files.writeString(file, text);
            try (var read = new SetAside(file)) { assertFalse(read.contains(1, 2, 3)); }
        }
    }

    @Test void theListIsBounded() {
        try (var many = new SetAside(folder.resolve("many.json"))) {
            for (int i = 0; i <= SetAside.MAX; i++) many.add(i, 64, 0);
            assertFalse(many.contains(0, 64, 0));
            assertTrue(many.contains(SetAside.MAX, 64, 0));
        }
    }
}
