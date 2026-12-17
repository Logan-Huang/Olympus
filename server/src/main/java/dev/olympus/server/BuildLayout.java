package dev.olympus.server;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

/** Plan work facing into the entrance, then rotate every local cell back into the approved design. */
final class BuildLayout {
    record Point(int x, int z) {}

    private final Blueprint local;
    private final int turns;
    private final boolean exact;

    BuildLayout(Blueprint blueprint, boolean exact) {
        var entrance = blueprint.door();
        turns = entrance.z() == 0 ? 0 : entrance.x() == blueprint.width() - 1 ? 1
                : entrance.z() == blueprint.depth() - 1 ? 2 : 3;
        local = blueprint.rotate(-turns);
        this.exact = exact;
    }

    boolean supported() {
        return local.width() <= 7 && local.depth() <= 7 && local.depth() >= 4
                && (local.light() == null || local.light().x() == center());
    }

    boolean exact() { return exact; }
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

    List<Integer> columns(int worker) {
        return switch (worker) {
            case 0 -> List.of(center());
            case 1 -> IntStream.range(0, center()).map(i -> center() - i - 1).boxed().toList();
            case 2 -> IntStream.range(center() + 1, local.width()).boxed().toList();
            default -> throw new IllegalArgumentException("No such worker");
        };
    }

    Map<String, Integer> cost(int worker) {
        var columns = columns(worker);
        var cost = new TreeMap<String, Integer>();
        for (var b : local.blocks()) {
            if (columns.contains(b.x())) cost.merge(b.item(), 1, Integer::sum);
        }
        return Map.copyOf(cost);
    }

    int plankCount(int worker) {
        return cost(worker).entrySet().stream().filter(e -> e.getKey().endsWith("_planks"))
                .mapToInt(Map.Entry::getValue).sum();
    }
}
