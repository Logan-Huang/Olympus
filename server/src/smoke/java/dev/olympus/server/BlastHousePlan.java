package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.LinkedHashMap;
import java.util.Map;

/** A small snowed-in lodge with everything a blast can take: a stone base, posts, panes, a door, a stair roof, lanterns and chests. */
final class BlastHousePlan {
    private BlastHousePlan() {}

    static final int WIDE = 11, HIGH = 9, DEEP = 9;
    private static final int WEST = 1, EAST = 9, NORTH = 1, SOUTH = 7;

    /** A wooden hut, for a crew that is still building when the blast comes. */
    static SchematicProbe.Spec hut() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < 7; x++) for (int z = 0; z < 6; z++) {
            put(b, x, 0, z, "spruce_planks");
            put(b, x, 4, z, "spruce_planks");
            if (x > 0 && x < 6 && z > 0 && z < 5) continue;
            boolean post = (x == 0 || x == 6) && (z == 0 || z == 5);
            for (int y = 1; y <= 3; y++) if (y == 3 || x != 3 || z != 5) put(b, x, y, z, post ? "spruce_log[axis=y]" : "spruce_planks");
        }
        return new SchematicProbe.Spec("Building-Hut", 7, 5, 6, b);
    }

    static SchematicProbe.Spec lodge() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = WEST; x <= EAST; x++) for (int z = NORTH; z <= SOUTH; z++) {
            boolean ring = x == WEST || x == EAST || z == NORTH || z == SOUTH;
            put(b, x, 0, z, ring ? "sandstone" : "spruce_planks");
            if (!ring) continue;
            boolean post = (x == WEST || x == EAST) && (z == NORTH || z == SOUTH) || (z == NORTH || z == SOUTH) && x == 5;
            for (int y = 1; y <= 3; y++) {
                boolean pane = y == 2 && (x == 3 || x == 7 || (x == WEST || x == EAST) && (z == 3 || z == 5));
                put(b, x, y, z, post ? "spruce_log[axis=y]" : pane ? "glass_pane" + sides(x == WEST || x == EAST)
                        : y == 1 ? "stone_bricks" : "spruce_planks");
            }
        }
        // The way in, on the south side.
        for (int y = 1; y <= 2; y++) put(b, 4, y, SOUTH, "spruce_door[facing=north,half=" + (y == 1 ? "lower" : "upper")
                + ",hinge=left,open=false,powered=false]");
        put(b, 4, 0, 8, "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
        // Wall plates, gables, and a beam under the ridge with two lanterns.
        for (int x = WEST; x <= EAST; x++) for (int z : new int[]{NORTH, SOUTH}) put(b, x, 4, z, "spruce_log[axis=x]");
        for (int x : new int[]{WEST, EAST}) for (int y = 4; y <= 7; y++) for (int z = y - 3; z <= 11 - y; z++) put(b, x, y, z, "spruce_planks");
        for (int x = WEST + 1; x < EAST; x++) put(b, x, 6, 4, "spruce_log[axis=x]");
        for (int x : new int[]{3, 7}) put(b, x, 5, 4, "lantern[hanging=true,waterlogged=false]");
        for (int x = 0; x < WIDE; x++) {
            for (int k = 0; k < 4; k++) {
                put(b, x, 4 + k, k, "spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]");
                put(b, x, 4 + k, 8 - k, "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]");
            }
            put(b, x, 8, 4, "spruce_slab[type=bottom,waterlogged=false]");
        }
        // The room: stores along the north wall, a bench, a rug and a torch.
        put(b, 2, 1, 2, "chest[facing=south,type=right,waterlogged=false]");
        put(b, 3, 1, 2, "chest[facing=south,type=left,waterlogged=false]");
        put(b, 8, 1, 6, "chest[facing=west,type=single,waterlogged=false]");
        put(b, 8, 1, 2, "crafting_table");
        put(b, 7, 1, 2, "furnace[facing=south,lit=false]");
        for (int x : new int[]{5, 6}) put(b, x, 1, 4, "white_carpet");
        put(b, 2, 2, 6, "wall_torch[facing=east]");
        put(b, 5, 3, 2, "wall_torch[facing=south]");
        return new SchematicProbe.Spec("Frostpine-Lodge", WIDE, HIGH, DEEP, b);
    }

    private static String sides(boolean along) {
        return along ? "[east=false,north=true,south=true,waterlogged=false,west=false]" : "[east=true,north=false,south=false,waterlogged=false,west=true]";
    }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) { b.put(new BlockPos(x, y, z), "minecraft:" + state); }
}
