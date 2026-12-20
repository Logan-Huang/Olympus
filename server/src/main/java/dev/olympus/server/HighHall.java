package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.util.ArrayList;
import java.util.List;

/** Raise the continuous ceiling one course. Retain the end galleries as access and safe descent. */
final class HighHall {
    private HighHall() {}

    /** A steeper central gable on the two finial styles. Leave the roofers a full working deck. */
    static List<Block> crown(List<Block> raised) {
        var timber = raised.stream().filter(b -> b.role() == Role.POST).findFirst().orElseThrow().item();
        var panel = raised.stream().filter(b -> b.role() == Role.DOOR).findFirst().orElseThrow().item()
                .replace("_door", "_planks");
        var result = new ArrayList<Block>();
        for (var b : raised) {
            int offset = Math.abs(b.x() - BayHouse.WIDTH / 2);
            if (offset == 0 && b.y() == 5 || offset == 1 && b.y() == 4) {
                // Continue the front king post through the last course beneath
                // the finial. A panel at the rear keeps each wing within 64 logs.
                boolean post = offset == 0 && b.z() == 0;
                result.add(new Block(b.x(), b.y(), b.z(), post ? timber : panel, post ? Role.POST : Role.ROOF));
                result.add(new Block(b.x(), b.y() + 1, b.z(), b.item(), b.role()));
            } else result.add(b);
        }
        return List.copyOf(result);
    }

    static List<Block> raise(int width, int depth, List<Block> old) {
        var cells = new Block[width][depth][6];
        for (var b : old) if (b.y() >= 0) cells[b.x()][b.z()][b.y()] = b;
        var out = new ArrayList<Block>();
        var wood = old.stream().filter(b -> b.role() == Role.DOOR).findFirst().orElseThrow().item().replace("_door", "_planks");
        var post = old.stream().filter(b -> b.role() == Role.POST).findFirst().orElseThrow().item();
        for (var b : old) {
            int x = b.x(), z = b.z();
            int edge = Math.min(x, width - 1 - x);
            var stack = cells[x][z];
            if (width == 7 && (z == 0 || z == depth - 1)) {
                if (edge == 1 && b.y() == 1 && b.role() == Role.WALL) {
                    out.add(new Block(x, 1, z, wood.replace("_planks", "_fence"), Role.WINDOW));
                    continue;
                }
                if (edge == 2 && b.y() >= 0 && b.y() < 2) {
                    out.add(new Block(x, b.y(), z, post, Role.POST));
                    continue;
                }
            }
            if (x == width / 2 && b.y() == 4 && b.item().endsWith("_slab") && stack[5] == null) {
                out.add(new Block(x, 4, z, wood, Role.ROOF));
                out.add(new Block(x, 5, z, b.item(), b.role()));
                continue;
            }
            // A solid entry jamb is the first support for the suspended lintel above the door.
            if (z == 0 && b.role() == Role.WINDOW && edge == width / 2 - 1) {
                out.add(new Block(x, 1, z, wood, Role.TRIM));
                continue;
            }
            if (b.y() == 2 && edge > 0) {
                // A gallery outside the front wall retains its low, sheltered porch.
                boolean porch = false;
                if (width == BayHouse.WIDTH && edge <= 2)
                    for (int i = z + 1; i <= 3; i++) {
                        var panel = cells[x][i][1];
                        if (panel != null && panel.role() == Role.WINDOW) porch = true;
                    }
                if (z == 0 || z == depth - 1 || stack[1] != null || porch) out.add(b);
                if (stack[3] == null || !solid(stack[3]))
                    out.add(new Block(x, 3, z, wood, Role.ROOF));
                continue;
            }
            if (b.y() == 3 && !solid(b)) out.add(new Block(x, 4, z, b.item(), b.role()));
            else out.add(b);
        }
        return List.copyOf(out);
    }

    private static boolean solid(Block b) {
        return !b.item().endsWith("_stairs") && !b.item().endsWith("_slab") && b.role() != Role.RAILING;
    }
}
