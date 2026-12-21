package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.PortalBook.Kind;
import dev.olympus.server.PortalBook.Spot;
import net.minecraft.core.BlockPos;

import java.util.function.Predicate;

/** Server-thread bridge between what a worker sees and the shared book of portals and lava pools. */
final class Portals {
    private Portals() {}

    static String dimension(net.minecraft.server.level.ServerPlayer p) { return p.level().dimension().identifier().toString(); }

    /** Record a first-hand sighting. Protected ground and places without a safe front are never recorded. */
    static void saw(PortalBook book, EntityPlayerMPFake p, Kind kind, BlockPos at, BlockPos front) {
        if (!Protection.permits(p, at) || !Protection.permits(p, front)) return;
        var spot = new Spot(kind, dimension(p), LandmarkSight.point(at), LandmarkSight.point(front), p.getUUID(),
                p.level().getGameTime());
        if (book.record(spot)) Olympus.LOG.info("event=portal_book kind={} agent={} at={} dimension={}", kind,
                p.getScoreboardName(), at.toShortString(), spot.dimension());
    }

    /** Obsidian this close to a known portal is its frame, and stays where it is. */
    static boolean frame(PortalBook book, EntityPlayerMPFake p, BlockPos at) {
        return book.nearest(Kind.PORTAL, dimension(p), LandmarkSight.point(at), 5, spot -> Math.abs(spot.at().y() - at.getY()) <= 6) != null;
    }

    static Spot nearest(PortalBook book, EntityPlayerMPFake p, Kind kind, double range, Predicate<Spot> usable) {
        return book.nearest(kind, dimension(p), LandmarkSight.point(p.blockPosition()), range, usable);
    }
}
