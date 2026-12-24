package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import dev.olympus.server.FieldNotes.Point;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Lit portals and lava pools that crew members saw themselves, in either dimension. An entry is only a place to walk
 * to and look again: a portal that has gone is forgotten by whoever finds it missing. The book also keeps which
 * houses were designed with a portal and don't have it yet.
 */
final class PortalBook implements AutoCloseable {
    static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether";
    private static final int PER_KIND = 48;

    enum Kind { PORTAL, LAVA }

    /** {@code front} is where the witness could stand: beside the pool, or one step in front of the portal. */
    record Spot(Kind kind, String dimension, Point at, Point front, UUID witness, long seen) {
        Spot {
            if (kind == null || at == null || front == null || witness == null || seen < 0
                    || !OVERWORLD.equals(dimension) && !NETHER.equals(dimension)
                    || Math.abs(at.x() - front.x()) > 96 || Math.abs(at.y() - front.y()) > 96 || Math.abs(at.z() - front.z()) > 96)
                throw new IllegalArgumentException("Bad portal report");
        }

        /** The witness stood close enough that walking to {@code front} brings the place back into view. */
        boolean close() { return gap() <= 6; }

        private double gap() { return Math.hypot(at.x() - front.x(), at.z() - front.z()); }

        double distance(Point from) { return Math.hypot(at.x() - from.x(), at.z() - from.z()); }

        private boolean same(Spot other) {
            int reach = kind == Kind.PORTAL ? 3 : 8;
            return kind == other.kind && dimension.equals(other.dimension) && Math.abs(at.x() - other.at.x()) <= reach
                    && Math.abs(at.y() - other.at.y()) <= reach && Math.abs(at.z() - other.at.z()) <= reach;
        }
    }

    private record Archive(int version, UUID world, List<Spot> spots, List<PortalCourt> courts, boolean wished,
                           List<NetherNotes.Find> finds, List<NetherNotes.Miss> misses) {}

    private static final int COURTS = 8;
    private final List<Spot> spots = new ArrayList<>();
    /** Finished houses still waiting for the portal their design asked for, oldest first. */
    private final List<PortalCourt> courts = new ArrayList<>();
    /** The house being built now should get one. */
    private boolean wished;
    /** What earlier trips found and did not find. Older archives have none. */
    private NetherNotes notes = new NetherNotes();
    private final UUID world;
    private final LiveSnapshotWriter<Archive> writer;

    PortalBook(Path root) {
        var file = root.resolve("olympus-portals.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(root);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) load(file, id);
        } catch (RuntimeException | IOException failure) {
            // Leave unreadable data untouched. This session's sightings remain usable.
            spots.clear();
            courts.clear();
            wished = false;
            notes = new NetherNotes();
            id = null;
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=portals_unavailable type=" + failure.getClass().getSimpleName());
        }
        world = id;
        writer = world == null ? null : new LiveSnapshotWriter<>(file);
    }

    private void load(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 131072)
            throw new IOException("Unexpected portal archive");
        var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var archive = gson.fromJson(Files.readString(file), Archive.class);
        if (archive == null || archive.version != 1 || !id.equals(archive.world) || archive.spots == null
                || archive.spots.size() > PER_KIND * Kind.values().length || archive.courts == null
                || archive.courts.size() > COURTS || archive.courts.contains(null)) throw new IOException("Wrong world or version");
        var seen = new HashSet<Point>();
        for (var spot : archive.spots) {
            if (spot == null || !Roster.known(spot.witness()) || !seen.add(spot.at())) throw new IOException("Invalid portal data");
            spots.add(spot);
        }
        courts.addAll(archive.courts);
        wished = archive.wished;
        notes = new NetherNotes(archive.finds, archive.misses);
    }

    boolean wished() { return wished; }

    NetherNotes notes() { return notes; }

    /** After a trip changed the notes. */
    void noted() { publish(); }

    void wish(boolean portal) {
        if (wished == portal) return;
        wished = portal;
        publish();
    }

    /** A finished house that should get a portal next. */
    void plan(PortalCourt court) {
        courts.removeIf(court::same);
        if (courts.size() >= COURTS) courts.removeFirst();
        courts.add(court);
        publish();
    }

    /** The nearest house still waiting for its portal. */
    PortalCourt court(double x, double z, double range) {
        return courts.stream().filter(c -> Math.hypot(c.centerX() - x, c.centerZ() - z) <= range)
                .min(java.util.Comparator.comparingDouble(c -> Math.hypot(c.centerX() - x, c.centerZ() - z))).orElse(null);
    }

    void built(PortalCourt court) { if (courts.removeIf(court::same)) publish(); }

    /** A failed try. After three the crew stops trying on its own, and this is false. */
    boolean missed(PortalCourt court) {
        for (int i = 0; i < courts.size(); i++) if (courts.get(i).same(court)) {
            var next = courts.get(i).misses() + 1 >= PortalCourt.MISSES ? null : courts.get(i).missed();
            if (next == null) courts.remove(i);
            else courts.set(i, next);
            publish();
            return next != null;
        }
        return false;
    }

    /** Remember a sighting by a crew member. True when nobody had reported this place before. */
    boolean record(Spot sighting) {
        if (!Roster.known(sighting.witness())) return false;
        var old = spots.stream().filter(sighting::same).findFirst().orElse(null);
        // A glance from a hilltop must not replace the step someone stood on right in front of it.
        var spot = old == null || old.gap() >= sighting.gap() ? sighting : new Spot(old.kind(), old.dimension(), old.at(),
                old.front(), old.witness(), Math.max(old.seen(), sighting.seen()));
        if (old != null && old.front().equals(spot.front()) && Math.abs(spot.seen() - old.seen()) < 1200) return false;
        if (old != null) spots.remove(old);
        var peers = spots.stream().filter(s -> s.kind() == spot.kind()).toList();
        if (peers.size() >= PER_KIND) spots.remove(peers.getFirst());
        spots.add(spot);
        publish();
        return old == null;
    }

    void forget(Spot spot) {
        if (spots.remove(spot)) publish();
    }

    Spot nearest(Kind kind, String dimension, Point here, double range, Predicate<Spot> usable) {
        Spot best = null;
        double nearest = range;
        for (var spot : spots) {
            if (spot.kind() != kind || !spot.dimension().equals(dimension)) continue;
            double distance = spot.distance(here);
            if (distance > nearest || !usable.test(spot)) continue;
            best = spot;
            nearest = distance;
        }
        return best;
    }

    /** Whether the crew knows a lit portal on the Overworld side. */
    boolean lit() { return spots.stream().anyMatch(s -> s.kind() == Kind.PORTAL && s.dimension().equals(OVERWORLD)); }

    static String reply(Spot spot, Point here) {
        if (spot == null) return "We haven't seen a portal here yet. Say “go to the nether” and one of us will build one "
                + "and go through, or “build a nether portal” to just build it.";
        int blocks = (int) Math.round(spot.distance(here));
        return "The nearest portal we know is at " + spot.front().x() + ", " + spot.front().y() + ", " + spot.front().z()
                + (blocks < 4 ? ", right here." : ", " + blocks + " blocks " + bearing(here, spot.at()) + ".")
                + " Say “go to the nether” and one of us will take it.";
    }

    private static String bearing(Point from, Point to) {
        double angle = Math.toDegrees(Math.atan2(to.x() - from.x(), from.z() - to.z()));
        return List.of("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")
                .get(Math.floorMod((int) Math.round(angle / 45), 8));
    }

    private void publish() {
        if (writer != null) writer.publish(archive());
    }

    @Override public void close() {
        if (writer != null) writer.finish(archive());
    }

    private Archive archive() { return new Archive(1, world, List.copyOf(spots), List.copyOf(courts), wished,
            notes.finds(), notes.misses()); }
}
