package dev.olympus.server;

import dev.olympus.server.Card.Better;

import java.util.List;
import java.util.function.BiPredicate;

/** How long {@link QuarryScan} takes to settle on a stone ledge, polled as {@code Quarry.choose} does. */
final class Ledge {
    record Field(String id, BiPredicate<Integer, Integer> stone, double nearest) {}

    static List<Field> fields() {
        return List.of(
                new Field("gather.ledge_near", (x, z) -> x >= 3, 3),
                new Field("gather.ledge_far", (x, z) -> z <= -11, 11),
                // One boulder off to a corner, and a bigger cliff farther away.
                new Field("gather.ledge_boulder", (x, z) -> x == 4 && z == 5 || x <= -9, Math.hypot(4, 5)),
                new Field("gather.ledge_none", (x, z) -> x > 12, 0));
    }

    static Card run(Field field) {
        var scan = new QuarryScan();
        int ticks = 0, rays = 0;
        QuarryScan.Offset found = null;
        while (found == null && !scan.exhausted()) {
            ticks++;
            for (int i = 0; i < QuarryScan.PER_TICK && !scan.exhausted() && found == null; i++) {
                var offset = scan.next();
                rays++;
                if (field.stone().test(offset.x(), offset.z())) found = offset;
            }
        }
        double distance = found == null ? 0 : Math.sqrt(found.distanceSquared());
        boolean passed = Math.abs(distance - field.nearest()) < 1e-9;
        return new Card(field.id()).planner("scan_ticks", ticks, Better.LOWER).planner("sight_rays", rays, Better.LOWER)
                .planner("ledge_distance", distance, Better.LOWER).reference("nearest_ledge", field.nearest())
                .end(passed, found == null ? "reported no stone in range" : passed ? "nearest ledge" : "missed a nearer ledge");
    }
}
