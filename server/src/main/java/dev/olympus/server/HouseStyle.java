package dev.olympus.server;

import dev.olympus.server.Blueprint.Block;
import dev.olympus.server.Blueprint.Role;

import java.util.ArrayList;
import java.util.List;

/** Small timber houses. All roof tiers sit on full blocks, with a free eave along each long side. */
final class HouseStyle {
    static final List<String> STYLES = List.of("medieval", "nordic", "rustic", "japanese",
            "modern", "greek", "gothic", "fantasy", "watchtower", "lodge");

    private HouseStyle() {}

    static boolean accepts(String style, int width, int depth, String wood, int turns) {
        if (StudioHouses.accepts(style, width, depth))
            return CraftPlan.woods().contains(wood) && turns >= -1 && turns <= 3;
        if ("lodge".equals(style)) return width == ForestLodge.WIDTH && depth == ForestLodge.DEPTH
                && CraftPlan.woods().contains(wood) && turns >= -1 && turns <= 3;
        if (width == BayHouse.WIDTH && depth == BayHouse.DEPTH) return STYLES.contains(style)
                && !style.equals("watchtower") && CraftPlan.woods().contains(wood) && turns >= -1 && turns <= 3;
        return STYLES.contains(style) && (width == 5 || width == 7) && depth >= 5 && depth <= 7
                && CraftPlan.woods().contains(wood) && turns >= -1 && turns <= 3
                && (!style.equals("watchtower") || width == 7 && depth == 7);
    }

    static List<Block> generate(String style, int width, int depth, String wood) {
        if (!accepts(style, width, depth, wood, 0)) throw new IllegalArgumentException("Unsupported house design");
        if (StudioHouses.STYLES.contains(style)) return StudioHouses.generate(style, width, wood);
        if (style.equals("lodge")) return ForestLodge.generate(wood);
        if (width == BayHouse.WIDTH) return BayHouse.generate(style, wood);
        String boards = wood + "_planks";
        String post = wood + switch (wood) {
            case "crimson", "warped" -> "_stem";
            case "bamboo" -> "_block";
            default -> "_log";
        };
        var plan = new ArrayList<Block>();
        boolean tower = style.equals("watchtower");
        int middle = width / 2;
        for (int z = 0; z < depth; z++) {
            int end = Math.min(z, depth - 1 - z);
            for (int x = 0; x < width; x++) {
                int side = Math.min(x, width - 1 - x);
                boolean corner = side == 0 && end == 0;
                boolean edge = side == 0 || end == 0;
                if (z == 0 && x == middle) {
                    plan.add(new Block(x, 0, z, wood + "_door", Role.DOOR));
                } else if (edge) {
                    boolean beam = corner || upright(style, side, end, x, z, middle);
                    boolean window = !beam && side == 0 && window(style, z, end, depth);
                    plan.add(new Block(x, 0, z, beam ? post : boards, beam ? Role.POST : Role.WALL));
                    plan.add(new Block(x, 1, z, window ? wood + "_fence" : beam ? post : boards,
                            window ? Role.WINDOW : beam ? Role.POST : Role.WALL));
                }
                if (tower && x == 5 && z == 1) {
                    for (int y = 0; y <= 2; y++) plan.add(new Block(x, y, z, "ladder", Role.LADDER));
                    continue;
                }
                plan.add(new Block(x, 2, z, corner ? post : boards, corner ? Role.POST : edge ? Role.TRIM : Role.ROOF));
                if (tower && side >= 2 && end >= 2) {
                    if (side == 2 && end == 2) {
                        plan.add(new Block(x, 3, z, post, Role.POST));
                        plan.add(new Block(x, 4, z, post, Role.POST));
                    } else if (side == 2 || z == 4) {
                        plan.add(new Block(x, 3, z, wood + "_fence", Role.RAILING));
                    }
                    plan.add(new Block(x, 5, z, boards, Role.ROOF));
                }
                int height = height(style, side, end, x, z, middle, depth);
                for (int tier = 1; tier <= height; tier++) {
                    String tile = boards;
                    if (tier == height) {
                        boolean slab = x == middle || style.equals("japanese") && end <= 1
                                || style.equals("greek") && end != 0;
                        tile = wood + (slab ? "_slab" : "_stairs");
                    }
                    plan.add(new Block(x, 2 + tier, z, tile, Role.ROOF));
                }
            }
        }
        return List.copyOf(plan);
    }

    private static boolean upright(String style, int side, int end, int x, int z, int middle) {
        return switch (style) {
            case "medieval" -> end == 0 && Math.abs(x - middle) == 1;
            case "nordic" -> side == 0 && end == 2;
            case "rustic" -> false;
            case "japanese" -> side == 0 && z % 2 == 0;
            case "modern", "watchtower" -> end == 0 && x == 1;
            case "greek" -> end == 0 && x % 2 == 1;
            case "gothic" -> side == 0 && end == 1 || z == 0 && Math.abs(x - middle) == 1;
            case "fantasy" -> end == 0 && x == middle - 1 || side == 0 && z == 2;
            default -> throw new IllegalArgumentException("Unknown style");
        };
    }

    private static boolean window(String style, int z, int end, int depth) {
        return switch (style) {
            case "medieval", "nordic" -> z % 2 == 1 || end == 1;
            case "rustic" -> z == depth / 2;
            case "gothic" -> end == 2;
            case "greek" -> end == 1;
            default -> true;
        };
    }

    /** Elevation measured from the top of the eave. No floating cells or inaccessible overhangs. */
    private static int height(String style, int side, int end, int x, int z, int middle, int depth) {
        if (side == 0) return 0;
        return switch (style) {
            case "medieval" -> side;                                       // steep gable
            case "nordic" -> Math.min(side, end + 1);                       // clipped gable
            case "rustic" -> x == middle ? 2 : 1;                           // continuous ridge above the stair runs
            case "japanese" -> Math.min(side, Math.min(2, end));            // two nested roof tiers
            case "modern", "watchtower" -> 0;                               // flat fascia
            case "greek" -> end == 0 ? side : 1;                            // paired pediments
            case "gothic" -> end == 0 || x == middle ? side : 1;            // raised ridge
            case "fantasy" -> Math.min(side, z < depth / 2 ? 1 : end + 1); // offset peak
            default -> throw new IllegalArgumentException("Unknown style");
        };
    }
}
