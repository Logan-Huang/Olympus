package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;
import java.util.ArrayList;
import java.util.List;

/** Compact flat roof or a stepped parapet. Only the front door and workbench need a tree. */
final class SandHouse {
    static final List<String> STYLES = List.of("modern", "greek");

    static String name(String style, String shell) {
        return (style.equals("modern") ? "Modern " : "Greek ") + shell.replace('_', ' ') + " house";
    }

    static boolean stone(String item) {
        return item.equals("sandstone") || item.equals("red_sandstone");
    }

    static String shell(Blueprint plan) {
        if (plan.imported() || plan.width() != 7 || plan.depth() != 7) return null;
        for (var b : plan.blocks()) if (b.role() == Role.POST && stone(b.item())) return b.item();
        return null;
    }

    static Blueprint plan(String style, String shell, String wood, int turns) {
        if (!STYLES.contains(style) || !stone(shell) || !HouseStyle.accepts(style, 7, 7, wood, turns))
            throw new IllegalArgumentException("Invalid sandstone house");
        var cells = new ArrayList<Block>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) {
            boolean side = x == 0 || x == 6, end = z == 0 || z == 6;
            if (x == 3 && z == 0) cells.add(new Block(x, 0, z, wood + "_door", Role.DOOR));
            else if (side || end) for (int y = 0; y < 2; y++)
                cells.add(new Block(x, y, z, shell, side && end ? Role.POST : Role.WALL));
            cells.add(new Block(x, 2, z, shell, side || end ? Role.TRIM : Role.ROOF));
            if (style.equals("greek") && end && x > 0 && x < 6)
                cells.add(new Block(x, 3, z, shell, Role.ROOF));
        }
        return Blueprint.sandHouse(cells, turns);
    }
}
