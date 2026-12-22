package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

/** Test-only reproduction of the occupied rear wall of a proposed 7 by 7 house. */
public final class SiteNotesProbe {
    static final BlockPos MARKER = new BlockPos(-2, -60, -12);

    private SiteNotesProbe() {}

    public static void checkMarker(ServerPlayer surveyor) {
        var p = (EntityPlayerMPFake) surveyor;
        var cell = new NavigationRoute.Cell(MARKER.getX(), MARKER.getZ());
        var notes = new SiteNotes();
        var before = notes.measure(p, NavigationTerrain.site(p), cell, 6);
        if (before.clearance() < 7 || !p.level().getBlockState(MARKER).isAir()
                || !p.level().setBlockAndUpdate(MARKER, Blocks.TORCH.defaultBlockState()))
            throw new AssertionError("Expected open ground before placing a test marker");
        var after = notes.measure(p, NavigationTerrain.site(p), cell, 6);
        if (!after.floor().usable() || after.clearance() != 0
                || !after.equals(notes.read(cell, p.getBlockY(), after.tick()))
                || !p.level().getBlockState(MARKER).is(Blocks.TORCH))
            throw new AssertionError("A visible torch must block building, remain walkable and invalidate old clearance");
        Olympus.LOG.info("SITE_MARKER before={} after={} walkable=true", before.clearance(), after.clearance());
    }
}
