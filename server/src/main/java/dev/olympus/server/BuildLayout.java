package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

/** Plan work facing into the entrance, then rotate every local cell back into the approved design. */
final class BuildLayout {
    record Point(int x, int z) {}

    /** Use the same boards as Studio. The room boundary and paid footings are authoritative. */
    static List<Point> studioFloor(Blueprint local, List<StudioFittings.Part> parts) {
        var requested = new HashSet<Point>();
        for (var p : parts) if (p.job() == StudioFittings.Job.FLOOR && p.height() == -1)
            requested.add(new Point(local.door().x() + p.across(), p.row()));
        return footprint(local).stream().filter(requested::contains).toList();
    }

    /** Derive the room from floor-level walls. A gap to the open edge is never a license to pave the yard. */
    static List<Point> footprint(Blueprint local) {
        if (!local.house() || !local.raised() || local.imported()) return List.of();
        var walls = new HashSet<Point>();
        var feet = new HashSet<Point>();
        for (var b : local.blocks()) {
            if (b.y() == 0 && b.role() != Blueprint.Role.LIGHT) walls.add(new Point(b.x(), b.z()));
            if (b.y() == -1) feet.add(new Point(b.x(), b.z()));
        }
        var queue = new ArrayDeque<Point>();
        var inside = new HashSet<Point>();
        queue.add(new Point(local.door().x(), 1));
        while (!queue.isEmpty()) {
            var p = queue.remove();
            if (walls.contains(p) || !inside.add(p)) continue;
            if (p.x() <= 0 || p.z() <= 0 || p.x() >= local.width() - 1 || p.z() >= local.depth() - 1)
                return List.of();
            queue.add(new Point(p.x() - 1, p.z()));
            queue.add(new Point(p.x() + 1, p.z()));
            queue.add(new Point(p.x(), p.z() - 1));
            queue.add(new Point(p.x(), p.z() + 1));
        }
        inside.removeAll(feet);
        return inside.stream().sorted(Comparator.comparingInt(Point::z).reversed()
                .thenComparingInt(p -> p.z() % 2 == 0 ? p.x() : -p.x())).toList();
    }

    private final Blueprint local;
    private final Blueprint plan;
    private final int turns;
    private final boolean exact;
    private final boolean lockedWood;

    BuildLayout(Blueprint blueprint, boolean exact) {
        this(blueprint, exact, false);
    }

    BuildLayout(Blueprint blueprint, boolean exact, boolean lockedWood) {
        plan = blueprint;
        var entrance = blueprint.door();
        turns = entrance.z() == 0 ? 0 : entrance.x() == blueprint.width() - 1 ? 1
                : entrance.z() == blueprint.depth() - 1 ? 2 : 3;
        local = blueprint.rotate(-turns);
        this.exact = exact || blueprint.imported();
        this.lockedWood = lockedWood;
    }

    boolean lockedWood() { return lockedWood; }
    String wood() { return StudioTimber.species(local.door().item()); }
    BuildLayout revised(Blueprint plan) { return new BuildLayout(plan, exact, lockedWood); }

    HouseTimber reserve(Map<String,Integer> cost, List<CraftPlan.Stack> inventory, boolean leader) {
        return lockedWood ? StudioTimber.reserve(cost, inventory, leader, wood())
                : HouseTimber.reserve(cost, inventory, leader);
    }

    boolean supported() {
        return local.galleries() || local.width() <= 7 && local.depth() <= 7 && local.depth() >= 4
                && (local.light() == null || local.light().x() == center());
    }

    boolean exact() { return exact; }
    boolean house() { return local.house(); }
    Blueprint plan() { return plan; }
    Blueprint local() { return local; }
    int center() { return local.door().x(); }

    Point point(int x, int z) {
        return switch (turns) {
            case 0 -> new Point(x, z);
            case 1 -> new Point(local.depth() - 1 - z, x);
            case 2 -> new Point(local.width() - 1 - x, local.depth() - 1 - z);
            default -> new Point(z, local.width() - 1 - x);
        };
    }

    Blueprint.Block world(Blueprint.Block block) {
        var p = point(block.x(), block.z());
        return new Blueprint.Block(p.x(), block.y(), p.z(), block.item(), block.role());
    }

    Blueprint stonework(Map<Blueprint.Block, String> stone) {
        if (stone.isEmpty()) return plan;
        var result = local.blocks().stream().map(b -> stone.containsKey(b)
                ? new Blueprint.Block(b.x(), b.y(), b.z(), stone.get(b), b.role()) : b).map(this::world).toList();
        return Blueprint.receipt(plan.width(), plan.depth(), result);
    }

    List<Integer> columns(int worker) {
        return switch (worker) {
            case 0 -> List.of(center());
            case 1 -> IntStream.range(0, center()).map(i -> center() - i - 1).boxed().toList();
            case 2 -> IntStream.range(center() + 1, local.width()).boxed().toList();
            default -> throw new IllegalArgumentException("No such worker");
        };
    }

    // Without a low center beam the lintel must be placed from a neighboring completed jamb.
    int lowerColumn(Blueprint.Block block) {
        return local.raised() && block.y() == 2 && block.z() == 0 && block.x() == center()
                ? center() - 1 : block.x();
    }

    /** Only the first yard tile directly in front of this wall has a surveyed step back. */
    boolean blockedFront(Blueprint.Block block, int dx, int dz) {
        return house() && block.z() == 0 && point(block.x(), -1).equals(new Point(dx, dz));
    }

    /** Shared ordering for physical placement and validating an interrupted run. */
    List<Blueprint.Block> lower(int column, java.util.Set<Integer> lamps) {
        return local.blocks().stream().filter(block -> lowerColumn(block) == column && block.y() >= 0 && block.y() <= 2
                        && block.role() != Blueprint.Role.LADDER
                        && (block.role() != Blueprint.Role.LIGHT || !lamps.contains(column)))
                .sorted(java.util.Comparator.comparingInt(Blueprint.Block::z).reversed()
                        .thenComparingInt(b -> b.role() == Blueprint.Role.DOOR || b.role() == Blueprint.Role.LIGHT
                                ? 3 : b.y()).thenComparingInt(Blueprint.Block::x))
                .toList();
    }

    private boolean assigned(Blueprint.Block block, int worker, List<Integer> columns) {
        if (block.y() < 0) return worker == 0;
        if (block.y() > 2) return worker == (!local.tower() && block.x() < center() ? 1 : 2);
        return columns.contains(lowerColumn(block));
    }

    List<Blueprint.Block> upper(int worker) {
        return local.blocks().stream().filter(b -> b.y() > 2 && assigned(b, worker, List.of())).toList();
    }

    Map<String, Integer> cost(int worker) { return cost(worker, b -> true); }

    /** What a worker still has to bring when some of the cells have been placed already. */
    Map<String, Integer> cost(int worker, java.util.function.Predicate<Blueprint.Block> owed) {
        var columns = columns(worker);
        var cost = new TreeMap<String, Integer>();
        for (var b : local.blocks()) {
            if (assigned(b, worker, columns) && owed.test(b)) cost.merge(b.item(), 1, Integer::sum);
        }
        return Map.copyOf(cost);
    }

    int plankCount(int worker) {
        return cost(worker).entrySet().stream().filter(e -> e.getKey().endsWith("_planks"))
                .mapToInt(Map.Entry::getValue).sum();
    }
}
