package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

class StudioDesignsTest {
    @Test void newestStudioExportIsTheOwnersLatestDesign(@TempDir Path config) throws Exception {
        assertNull(StudioDesigns.newest(config));
        var folder = Files.createDirectories(config.resolve("olympus-blueprints"));
        Files.writeString(folder.resolve("Tower.schem"), "x");
        Files.writeString(folder.resolve("Studio-Old-Shed.schem"), "x");
        Files.writeString(folder.resolve("Studio-Emberridge-Cottage.schem"), "x");
        Files.writeString(folder.resolve("Studio-Notes.json"), "x");
        Files.setLastModifiedTime(folder.resolve("Studio-Old-Shed.schem"), FileTime.fromMillis(1_000));
        Files.setLastModifiedTime(folder.resolve("Studio-Emberridge-Cottage.schem"), FileTime.fromMillis(2_000));
        // A newer non-Studio file is an import, not the owner's design.
        Files.setLastModifiedTime(folder.resolve("Tower.schem"), FileTime.fromMillis(3_000));
        assertEquals("Studio-Emberridge-Cottage.schem", StudioDesigns.newest(config));
        Files.createDirectory(folder.resolve("Studio-Folder.schem"));
        Files.setLastModifiedTime(folder.resolve("Studio-Folder.schem"), FileTime.fromMillis(4_000));
        assertEquals("Studio-Emberridge-Cottage.schem", StudioDesigns.newest(config));
    }

    @Test void projectsShowTheDesignName() {
        String auto = "Astra-12345678-1234-1234-1234-123456789abc.schem";
        assertTrue(StudioDesigns.title(auto).matches("[A-Z][a-z]+ [A-Z][a-z]+"));
        assertEquals(StudioDesigns.title(auto), StudioDesigns.title(new String(auto)));
        assertNotEquals("Astra House", StudioDesigns.title("Studio-Astra-House.schem"));
        assertEquals("Winter Spruce House", StudioDesigns.title("Studio-Astra-Winter-Spruce-House.schem"));
        assertEquals("Emberridge Cottage", StudioDesigns.title("Studio-Emberridge-Cottage.schem"));
        assertEquals("creeper_farm-7", StudioDesigns.title("creeper_farm-7.schem"));
        assertEquals("Studio-.schem", StudioDesigns.title("Studio-.schem"));
        assertTrue(BlueprintLibrary.valid("Studio-Emberridge-Cottage.schem"));
        assertFalse(BlueprintLibrary.valid("../Studio-x.schem"));
    }
}
