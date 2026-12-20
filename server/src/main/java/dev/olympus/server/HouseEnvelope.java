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
        boolean panel = FramePalette.panel(item);
        return switch (block.role()) {
            case DOOR -> noDoor && y == 0 && edges == 1 && family(item, "_door");
            case WINDOW -> edges == 1 && y == 1 && FramePalette.window(item);
            case POST -> y >= 0 && y <= 4 && (edges > 0 || y >= 3) && FramePalette.post(item);
            case RAILING -> edges == 0 && y == 3 && family(item, "_fence");
            case LADDER -> edges == 0 && y >= 0 && y <= 2 && item.equals("ladder");
            case WALL -> y >= 0 && y < 2 && edges > 0 && panel;
            case TRIM -> (y >= 2 || y >= 0 && edges > 0) && panel;
            case ROOF -> y >= 2 && panel || y > 2 && (FramePalette.stair(item) || FramePalette.slab(item));
            case FOUNDATION -> y == -1 && family(item, "_planks");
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
        var cells = new Block[width][7][depth];
        int fills = 0;
        for (var b : blocks) {
            if (b.y() < 0) {
                if (++fills > MAX_FILLS) throw invalid();
                continue;
            }
            cells[b.x()][b.y()][b.z()] = b;
            if (b == door) cells[b.x()][1][b.z()] = b;
        }
        boolean raised = width == 7 && depth == 7 && cells[3][2][3] == null;
        for (int x = 0; x < width; ++x) {
            for (int z = 0; z < depth; ++z) {
                var column = cells[x];
                boolean end = x == 0 || x == width - 1;
                boolean side = z == 0 || z == depth - 1;
                if ((column[2][z] != null) != (!raised || end || side)) throw invalid();
                if (raised && !end && !side && (column[3][z] == null || !FramePalette.panel(column[3][z].item())))
                    throw invalid();
                if (end || side) {
                    if (column[0][z] == null || column[1][z] == null) throw invalid();
                    if (end && side && (column[0][z].role() != Role.POST || column[1][z].role() != Role.POST)) {
                        throw invalid();
                    }
                    if (column[1][z].role() == Role.WINDOW && (front ? x : z) == span / 2) throw invalid();
                }
                int offset = front ? x : z;
                int inset = Math.min(offset, span - 1 - offset);
                int deck = raised && inset > 0 ? 3 : 2;
                if (deck == 3 && (column[3][z] == null || !FramePalette.panel(column[3][z].item()))) throw invalid();
                for (int y = deck + 1; y <= 6; ++y) {
                    // The roofer lays the lower eave on the return walk, leaving the front post open.
                    if (inset == 0 && raised && y == 3 && column[y][z] != null
                            && column[y][z].role() == Role.ROOF && family(column[y][z].item(), "_slab")
                            && (front ? z != door.z() : x != door.x())) continue;
                    if (column[y][z] != null && (column[y - 1][z] == null || y > deck + inset
                            || y == 6 && (!raised || !family(column[y][z].item(), "_slab"))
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
            else if (block.y() >= 6) throw invalid();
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
