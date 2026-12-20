package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;

import java.util.HashSet;
import java.util.Set;

/** A carpenter can leave a finished slope while the partner continues to supply the other side. */
final class GalleryWing {
    private GalleryWing() {}

    static boolean framed(BuildLayout layout, GalleryFrame frame, int side) {
        // The east carpenter also caps the center ridge. Its first log needs the
        // lintel paid by the west jamb even when the entire east wall is ready.
        if (side == 2 && layout.lower(layout.center() - 1, Set.of()).stream()
                .noneMatch(b -> b.x() == layout.center() && b.y() == 2 && b.z() == 0 && frame.paid(b))) return false;
        var columns = layout.columns(side);
        for (int x : columns.subList(0, columns.size() - 1))
            for (var b : layout.lower(x, Set.of(x))) if (!frame.paid(b)) return false;
        return true;
    }

    /** The center ridge belongs to the east roofer. The lintel is part of the west jamb. */
    private static Set<Block> side(BuildLayout layout, int side) {
        var cells = new HashSet<Block>();
        for (int x : layout.columns(side))
            for (var b : layout.lower(x, Set.of())) cells.add(layout.world(b));
        for (var b : layout.upper(side)) cells.add(layout.world(b));
        return cells;
    }

    /** Only the porch light may still be owed after a roofer has descended. */
    static int finished(BuildLayout layout, Set<Block> receipts) {
        for (int i = 1; i <= 2; i++) {
            var wing = side(layout, i);
            if (wing.stream().allMatch(b -> b.role() == Blueprint.Role.LIGHT || receipts.contains(b))) return i;
        }
        return 0;
    }

    static boolean resumable(BuildLayout layout, Set<Block> center, Set<Block> receipts) {
        if (!receipts.containsAll(center)) return false;
        // Each side advances only along the actual BuildRow and HouseWork click order.
        // Optional porch lights may be left to the foreman after both builders land.
        int count = center.size(), complete = 0;
        for (int side = 1; side <= 2; ++side) {
            boolean gap = false;
            for (int column : layout.columns(side)) {
                for (var b : layout.lower(column, Set.of())) {
                    if (receipts.contains(layout.world(b))) {
                        if (gap) return false;
                        count++;
                    } else if (b.role() != Blueprint.Role.LIGHT) gap = true;
                }
            }
            for (var b : HouseWork.roofOrder(layout, side)) {
                if (!receipts.contains(layout.world(b))) gap = true;
                else if (gap) return false;
                else count++;
            }
            if (!gap) complete++;
        }
        // The two slopes may be interrupted independently. A finished roof belongs
        // to the completed-structure recovery path, never to a fresh climb.
        return count == receipts.size() && complete <= 1;
    }
}
