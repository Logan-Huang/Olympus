package dev.olympus.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SiteToolsTest {
    @Test
    void rockNeedsTheCheapestPickThatWorks() {
        assertEquals("wooden_pickaxe", SiteTools.choose(true, false, false, false, 0));
        assertEquals("stone_pickaxe", SiteTools.choose(true, false, false, false, 3));
        assertEquals("stone_pickaxe", SiteTools.choose(true, false, true, false, 0));
        assertEquals("wooden_shovel", SiteTools.choose(false, true, false, false, 0));
        assertNull(SiteTools.choose(true, false, false, true, 64), "Obsidian is no job for a site crew");
        assertNull(SiteTools.choose(false, false, false, false, 64));
    }
}
