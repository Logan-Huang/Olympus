package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.util.List;

/** Enforce the working envelope of the column crew and the roofer, including on journal restore. */
final class HouseEnvelope {
    static final int MAX_FILLS = 12;

    private HouseEnvelope() {}

    static boolean valid(Block block, int edges, boolean noDoor) {
        int y = block.y();
        var item = block.item();
        boolean timber = family(item, "_planks");
        return switch (block.role()) {
            case DOOR -> noDoor && y == 0 && edges == 1 && family(item, "_door");
            case WINDOW -> edges == 1 && y == 1 && family(item, "_fence");
            case POST -> y >= 0 && y <= 4 && (edges > 0 || y >= 3) && log(item);
            case RAILING -> edges == 0 && y == 3 && family(item, "_fence");
            case LADDER -> edges == 0 && y >= 0 && y <= 2 && item.equals("ladder");
            case WALL -> y >= 0 && y < 2 && edges > 0 && timber;
            case TRIM -> (y >= 2 || y >= 0 && edges > 0) && timber;
            case ROOF -> y >= 2 && timber || y > 2 && (family(item, "_stairs") || family(item, "_slab"));
            case FOUNDATION -> y == -1 && timber;
            case LIGHT -> false;
        };
    }

    static boolean family(String item, String suffix) {
        return item.endsWith(suffix) && CraftPlan.woods().contains(item.substring(0, item.length() - suffix.length()));
    }

    static boolean log(String item) {
        return !item.startsWith("stripped_") && CraftPlan.logFamily(item) != null
                && (item.endsWith("_log") || item.endsWith("_stem") || item.equals("bamboo_block"));
    }

    static void check(int width, int depth, List<Block> blocks, Block door) {
        if (door == null || width < 5 || width > 7 || depth < 5 || depth > 7) throw invalid();
        boolean front = door.z() == 0 || door.z() == depth - 1;
        int span = front ? width : depth;
        if (span % 2 == 0 || (front ? door.x() : door.z()) != span / 2) throw invalid();
        if (blocks.stream().anyMatch(b -> b.role() == Role.LADDER || b.role() == Role.RAILING
                || b.role() == Role.POST && b.y() > 2)) {
            tower(width, depth, door, blocks);
            return;
        }
        var cells = new Block[width][6][depth];
        int fills = 0;
        for (var b : blocks) {
            if (b.y() < 0) {
                if (++fills > MAX_FILLS) throw invalid();
                continue;
            }
            cells[b.x()][b.y()][b.z()] = b;
            if (b == door) cells[b.x()][1][b.z()] = b;
        }
        for (int x = 0; x < width; ++x) {
            for (int z = 0; z < depth; ++z) {
                var column = cells[x];
                boolean end = x == 0 || x == width - 1;
                boolean side = z == 0 || z == depth - 1;
                if (column[2][z] == null) throw invalid();
                if (end || side) {
                    if (column[0][z] == null || column[1][z] == null) throw invalid();
                    if (end && side && (column[0][z].role() != Role.POST || column[1][z].role() != Role.POST)) {
                        throw invalid();
                    }
                    if (column[1][z].role() == Role.WINDOW && (front ? x : z) == span / 2) throw invalid();
                }
                int offset = front ? x : z;
                int inset = Math.min(offset, span - 1 - offset);
                for (int y = 3; y <= 5; ++y) {
                    if (column[y][z] != null && (column[y - 1][z] == null || y > 2 + inset
                            || column[y - 1][z].item().endsWith("_stairs") || column[y - 1][z].item().endsWith("_slab")
                            || offset == span / 2 && column[y][z].item().endsWith("_stairs"))) throw invalid();
                }
            }
        }
    }

    /** Only the approved access shaft can interrupt a ceiling. Recheck every role after rotation. */
    private static void tower(int width, int depth, Block door, List<Block> blocks) {
        if (width != 7 || depth != 7) throw invalid();
        int turns = door.z() == 0 ? 0 : door.x() == 6 ? 1 : door.z() == 6 ? 2 : 3;
        var shape = HouseStyle.generate("watchtower", 7, 7, "oak");
        var actual = new Block[7][6][7];
        int filled = 0;
        for (var block : blocks) {
            if (block.y() == -1) filled++;
            else actual[block.x()][block.y()][block.z()] = block;
        }
        if (filled > MAX_FILLS || blocks.size() != shape.size() + filled) throw invalid();
        for (var b : shape) {
            int x = b.x();
            int z = b.z();
            for (int i = 0; i < turns; i++) {
                int old = x;
                x = 6 - z;
                z = old;
            }
            var cell = actual[x][b.y()][z];
            if (cell == null || cell.role() != b.role()
                    || cell.role() == Role.ROOF && !family(cell.item(), "_planks")) throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("House does not fit the protected work and roof access envelope");
    }
}
