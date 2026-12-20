package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.util.ArrayList;
import java.util.List;

/** Timber gables, a continuous ridge, a covered window bay and stepped side eaves.
 * The old high-hall plans remain legal receipts. Only new orders use this roof. */
final class Cottage {
    private Cottage() {}

    static boolean supported(String style, int width, int depth) {
        return depth == 7 && (width == 7 || width == 11) && !style.equals("watchtower") && !style.equals("modern")
                && !StudioHouses.STYLES.contains(style);
    }

    static List<Block> generate(String style, int width, String wood) {
        var original = firstEdition(style, width, wood);
        String timber = original.stream().filter(b -> b.role() == Role.POST).findFirst().orElseThrow().item();
        int mid = width / 2;
        return original.stream().map(b -> {
            if (b.z() != 0) return b;
            int gap = Math.abs(b.x() - mid);
            if (b.y() == 3 && gap == 0) return new Block(mid, 3, 0, wood + "_fence", Role.WINDOW);
            if (gap == 1 && b.y() == 3 || gap == 0 && b.y() == 5)
                return new Block(b.x(), b.y(), 0, timber, Role.POST);
            // Bridge from the solid course just behind the recessed window.
            if (gap == 0 && b.y() == 4) return new Block(mid, 4, 0, wood + "_planks", Role.TRIM);
            return b;
        }).toList();
    }

    /** The exact first-generation gable is still accepted when replaying a saved receipt. */
    static List<Block> firstEdition(String style, int width, String wood) {
        boolean wide = width == 11;
        int mid = width / 2;
        boolean left = !style.equals("nordic") && !style.equals("japanese");
        String base = wide && style.equals("medieval") ? "fantasy" : style;
        var hall = HighHall.raise(width, 7, HouseStyle.generate(base, width, 7, wood));
        String post = hall.stream().filter(b -> b.role() == Role.POST).findFirst().orElseThrow().item();
        String trim = switch (wood) {
            case "birch", "oak", "cherry", "pale_oak", "bamboo", "poplar" -> "spruce";
            default -> "oak";
        };
        var out = new ArrayList<Block>();
        for (var b : hall) {
            int x = b.x(), y = b.y(), z = b.z();
            int edge = Math.min(x, width - 1 - x);
            boolean end = z == 0 || z == 6;
            if (wide && x == 1 && z == 6) {
                out.add(b); // continuous flue, including its stone variant
                continue;
            }
            if (y > 3) continue;
            if (wide && z == 0 && edge == mid - 1 && y < 2) {
                out.add(new Block(x, y, z, post, Role.POST));
            } else if (!wide && y == 1 && edge == 0 && z >= 2 && z <= 4 && b.role() == Role.WALL) {
                out.add(new Block(x, y, z, wood + "_fence", Role.WINDOW));
            } else if (y == 3 && end || y == 2 && b.role() == Role.TRIM) {
                out.add(new Block(x, y, z, trim + "_planks", Role.TRIM));
            } else out.add(b);
        }
        for (int x = 0; x < width; ++x) for (int z = 0; z < 7; ++z) {
            int edge = Math.min(x, width - 1 - x);
            if (wide && x == 1 && z == 6) continue;
            boolean end = z == 0 || z == 6;
            if (edge == 0) {
                // Keep the front corner clear for the final descent.
                if (z > 0) out.add(new Block(x, 3, z, trim + "_slab", Role.ROOF));
                continue;
            }
            boolean ridge = x == mid;
            boolean bay = wide && (x < mid) == left && z < (style.equals("fantasy") ? 3 : 2);
            int cap = ridge ? 6 : edge == mid - 1 ? 5 : 4;
            boolean slab = ridge;
            if (wide) {
                // A small gable projects over the deeper porch. The other wing
                // steps smoothly up to the main ridge beneath a continuous verge.
                if (edge == 1) slab = true;
                if (edge == 2 && bay) { cap = 5; slab = true; }
                if (edge == 3 && !bay) { cap = 5; slab = true; }
            }
            if (style.equals("japanese") && end && edge < mid - 1) slab = true;
            if (style.equals("greek") && !end && edge == mid - 1) slab = true;
            for (int y = 4; y < cap; y++) {
                boolean king = wide && ridge && z == 0;
                out.add(new Block(x, y, z, king ? post : (end ? wood : trim) + "_planks",
                        king ? Role.POST : end ? Role.TRIM : Role.ROOF));
            }
            boolean finial = wide && ridge && end && BayHouse.spires(style);
            String tile = (end || ridge || edge == 1 ? trim : wood) + (slab ? "_slab" : "_stairs");
            out.add(new Block(x, cap, z, finial ? wood + "_fence" : tile, finial ? Role.RAILING : Role.ROOF));
        }
        return List.copyOf(out);
    }
}
