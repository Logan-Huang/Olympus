package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Where the crew's buildings stand and where one is going up, as plain boxes: the settlement's homes, the halls, finished
 * and paused blueprints and the yards of today's crews. Everybody who lives here knows that much, so nothing is looked up in the world.
 * Read again every five seconds. All of them stand in the Overworld.
 */
final class Precinct {
    private static final int FRESH = 100;
    private final Claims claims;
    private final ProjectJournal journal;
    private Supplier<SchematicArchive> archive = () -> null;
    private List<AABB> plots = List.of();
    private long readAt = Long.MIN_VALUE;

    Precinct(Claims claims, ProjectJournal journal) {
        this.claims = claims;
        this.journal = journal;
    }

    void archive(Supplier<SchematicArchive> source) { archive = source; }

    List<AABB> plots(Level level) {
        if (level.dimension() != Level.OVERWORLD) return List.of();
        long now = level.getGameTime();
        if (readAt == Long.MIN_VALUE || now - readAt >= FRESH || now < readAt) {
            readAt = now;
            plots = read();
        }
        return plots;
    }

    private List<AABB> read() {
        var found = new ArrayList<AABB>(claims.yards());
        if (journal == null) return found;
        for (var home : journal.settlement().completed()) found.add(box(home));
        var last = journal.latest();
        if (last != null && !last.verified().isEmpty()) found.add(box(last));
        for (var hall : journal.halls().finished())
            found.add(new AABB(hall.x(), hall.y(), hall.z(), hall.x() + hall.width(), hall.y() + 7, hall.z() + hall.depth()));
        var sites = archive.get();
        if (sites == null) return found;
        for (var site : sites.finished()) found.add(box(site));
        var paused = sites.latestUnfinished();
        if (paused != null) found.add(box(paused));
        return found;
    }

    private static AABB box(ProjectJournal.Entry home) {
        return new AABB(home.x(), home.y(), home.z(), home.x() + home.width(), home.y() + 6, home.z() + home.depth());
    }

    private static AABB box(SchematicArchive.Site site) {
        return new AABB(site.x(), site.y(), site.z(), site.x() + site.width(), site.y() + site.height(), site.z() + site.length());
    }

    /** Blocks to the nearest building or site. Zero inside one, infinite where nothing stands. */
    double distance(Level level, Vec3 at) {
        double best = Double.POSITIVE_INFINITY;
        for (var plot : plots(level)) best = Math.min(best, plot.distanceToSqr(at));
        return Math.sqrt(best);
    }

    boolean near(Level level, BlockPos at, double blocks) { return distance(level, Vec3.atCenterOf(at)) <= blocks; }

    /** The nearest building within some blocks, or null. */
    AABB nearest(Level level, Vec3 at, double blocks) {
        AABB nearest = null;
        double best = blocks * blocks;
        for (var plot : plots(level)) {
            double distance = plot.distanceToSqr(at);
            if (distance > best) continue;
            best = distance;
            nearest = plot;
        }
        return nearest;
    }

    /** How far outside the walls the night watch walks. */
    static final double ROUND = 10;
    /** Houses this near to each other are guarded together, up to that size. */
    private static final double TOGETHER = 28, SPAN = 96;

    List<Vec3> ring(Level level, Vec3 from) { return ring(plots(level), from); }

    /** Stops of a walk round the group of buildings that the nearest one belongs to, in order. */
    static List<Vec3> ring(List<AABB> plots, Vec3 from) {
        var left = new ArrayList<>(plots);
        left.sort(java.util.Comparator.comparingDouble(plot -> plot.distanceToSqr(from)));
        if (left.isEmpty()) return List.of();
        var group = left.removeFirst();
        for (boolean grown = true; grown; ) {
            grown = false;
            for (var i = left.iterator(); i.hasNext(); ) {
                var plot = i.next();
                var both = group.minmax(plot);
                if (!group.inflate(TOGETHER, 64, TOGETHER).intersects(plot) || both.getXsize() > SPAN || both.getZsize() > SPAN) continue;
                group = both;
                i.remove();
                grown = true;
            }
        }
        var way = group.inflate(ROUND, 0, ROUND);
        var stops = new ArrayList<Vec3>();
        side(stops, way.minX, way.minZ, way.maxX, way.minZ, from.y);
        side(stops, way.maxX, way.minZ, way.maxX, way.maxZ, from.y);
        side(stops, way.maxX, way.maxZ, way.minX, way.maxZ, from.y);
        side(stops, way.minX, way.maxZ, way.minX, way.minZ, from.y);
        return stops;
    }

    /** One side without its far corner, a stop at least every 24 blocks. */
    private static void side(List<Vec3> stops, double x, double z, double toX, double toZ, double y) {
        int legs = (int) Math.max(2, Math.ceil(Math.hypot(toX - x, toZ - z) / 24));
        for (int i = 0; i < legs; i++) stops.add(new Vec3(x + (toX - x) * i / legs, y, z + (toZ - z) * i / legs));
    }

    /** Level direction from the nearest building toward open ground, or zero with none within some blocks. */
    Vec3 outward(Level level, Vec3 at, double blocks) {
        var plot = nearest(level, at, blocks);
        return plot == null ? Vec3.ZERO : outward(plot, at);
    }

    /** Straight off the nearest wall. From inside, through the nearest one. */
    static Vec3 outward(AABB plot, Vec3 at) {
        double x = Math.clamp(at.x, plot.minX, plot.maxX), z = Math.clamp(at.z, plot.minZ, plot.maxZ);
        var off = new Vec3(at.x - x, 0, at.z - z);
        if (off.lengthSqr() > 1e-4) return off.normalize();
        double west = at.x - plot.minX, east = plot.maxX - at.x, north = at.z - plot.minZ, south = plot.maxZ - at.z;
        double least = Math.min(Math.min(west, east), Math.min(north, south));
        return least == west ? new Vec3(-1, 0, 0) : least == east ? new Vec3(1, 0, 0) : least == north ? new Vec3(0, 0, -1) : new Vec3(0, 0, 1);
    }
}
