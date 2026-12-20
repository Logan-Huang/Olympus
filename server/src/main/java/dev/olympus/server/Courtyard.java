package dev.olympus.server;

import dev.olympus.server.Townscape.Plot;

import java.util.ArrayList;
import java.util.List;

/** Receipt coordinates only. Even a perfect pair has to be walked and inspected before any work. */
record Courtyard(List<Tile> path, List<Edge> edges, Door first, Door last) {
    record Tile(int x, int y, int z) {}
    record Door(Tile feet, String item) {}
    record Edge(Tile inner, Tile outer) {}

    Courtyard {
        path = List.copyOf(path);
        edges = List.copyOf(edges);
    }

    static boolean wing(Plot p) {
        return BayHouse.dimensions(p.width(), p.depth()) || ForestLodge.dimensions(p.width(), p.depth());
    }

    private static int offset(Plot a, Plot b) {
        return (b.doorZ() - a.doorZ()) * a.dx() - (b.doorX() - a.doorX()) * a.dz();
    }

    /** The three-deep yards already surveyed by the crews meet across a six-block court. */
    static boolean facing(Plot a, Plot b) {
        int gap = a.gap(b);
        return (wing(a) || wing(b)) && gap >= 6 && gap <= 9 && Math.abs(a.y() - b.y()) <= 1
                && a.dx() == -b.dx() && a.dz() == -b.dz() && Math.abs(offset(a, b)) <= 2
                && (b.doorX() - a.doorX()) * a.dx() + (b.doorZ() - a.doorZ()) * a.dz() == gap + 1;
    }

    static Tile step(Plot p, int forward, int right) {
        return new Tile(p.doorX() + forward * p.dx() - right * p.dz(), p.y(),
                p.doorZ() + forward * p.dz() + right * p.dx());
    }

    private static Plot plot(ProjectJournal.Entry home, Blueprint.Block door) {
        return Plot.at(home.x(), home.y(), home.z(), home.width(), home.depth(), door);
    }

    private static Blueprint.Block entrance(ProjectJournal.Entry e) {
        return e.cells().stream().filter(b -> b.role() == Blueprint.Role.DOOR).findFirst().orElseThrow();
    }

    private static Edge seat(Plot p) {
        return new Edge(step(p, 1, 3), step(p, 1, 4));
    }

    private static boolean crowded(Tile tile, List<ProjectJournal.Entry> homes) {
        return homes.stream().anyMatch(h -> h.covers(tile.x(), tile.y(), tile.z()));
    }

    /** Only a new pair may trigger a link. Avoid stations at ±2 by bending within the second row. */
    static Courtyard from(List<ProjectJournal.Entry> homes) {
        if (homes.size() < 2 || !"built".equals(homes.getFirst().state())) return null;
        var newest = homes.getFirst();
        var door = entrance(newest);
        var a = plot(newest, door);
        for (int i = 1; i < homes.size(); i++) {
            var other = homes.get(i);
            if (!"built".equals(other.state())) continue;
            var far = entrance(other);
            var b = plot(other, far);
            if (!facing(a, b)) continue;
            var path = new ArrayList<Tile>();
            int jog = Integer.signum(offset(a, b));
            // Split at the midpoint. Each approach stays at its own threshold's height.
            int gap = a.gap(b);
            path.add(step(a, 1, 0));
            path.add(step(a, 2, 0));
            if (jog != 0) path.add(step(a, 2, jog));
            for (int n = 3; n <= gap / 2; n++) path.add(step(a, n, jog));
            int bend = offset(a, b) - jog;
            for (int n = gap - gap / 2; n >= 3; n--) path.add(step(b, n, bend));
            if (bend != 0) path.add(step(b, 2, bend));
            path.add(step(b, 2, 0));
            path.add(step(b, 1, 0));
            if (path.stream().anyMatch(p -> crowded(p, homes))) continue;
            var edges = List.of(seat(a), seat(b));
            if (edges.stream().anyMatch(e -> crowded(e.inner(), homes) || crowded(e.outer(), homes))) edges = List.of();
            return new Courtyard(path, edges, new Door(step(a, 0, 0), door.item()), new Door(step(b, 0, 0), far.item()));
        }
        return null;
    }
}
