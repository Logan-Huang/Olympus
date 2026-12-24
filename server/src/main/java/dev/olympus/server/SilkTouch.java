package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** What only a tool with Silk Touch brings home, and who carries one. The tool in the pack is the whole record of it. */
final class SilkTouch {
    private SilkTouch() {}

    static boolean needs(String item) {
        var source = WildSource.of(item);
        return source != null && source.tool() == WildSource.Tool.SILK;
    }

    /** The slot of a usable tool with Silk Touch, a shovel before any other, or -1. */
    static int slot(EntityPlayerMPFake p) { return StudioHarvest.silk(p); }
}
