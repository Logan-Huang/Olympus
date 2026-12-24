package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Geometry of the two orders that stalled side by side: a compact sandstone cottage, copied from the assignment, and a
 * synthetic spruce lodge of the size and bill of the real one. All positions are offsets from the plan's own corner.
 * Test fixtures only. Nothing here is known to the shipped builder.
 */
final class TwinPlans {
    private TwinPlans() {}

    /** Corner of the cottage, seen from the corner of the lodge. Three open rows lie between the two footprints. */
    static final BlockPos COTTAGE_AT = new BlockPos(23, 0, 17);
    /** What already stood when both orders were resumed. */
    static final int LODGE_TARGETS = 1240, LODGE_STANDING = 476, COTTAGE_STANDING = 130;

    private static final String[] COTTAGE = {
            "LSSSSSL  L.....L  L.....L  PPPPPPP  .S...S.  ..SSS..",
            ".SSSSS.  .LS.SL.  .LS.SL.  PLSPSLP  .SS.SS.  ..SSS..",
            ".SPPPS.  .SP..S.  .S...S.  PS...SP  .S...S.  ..SSS..",
            ".SPPPS.  .S..PS.  .......  PS...SP  .S...S.  ..SSS..",
            ".SPPPS.  .SC.PS.  .S...S.  PS...SP  .S...S.  ..SSS..",
            ".SSSSS.  .LSSSL.  .LS.SL.  PLSSSLP  .SSSSS.  ..SSS..",
            ".......  .......  .......  P.....P  .S...S.  ..SSS.."};

    /** 7 wide, 7 deep, 6 high: 91 sandstone, 32 spruce planks, 18 spruce logs and a crafting table. */
    static SchematicProbe.Spec cottage() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) {
            var block = switch (COTTAGE[z].charAt(y * 9 + x)) {
                case 'S' -> "sandstone";
                case 'P' -> "spruce_planks";
                case 'L' -> "spruce_log[axis=y]";
                case 'C' -> "crafting_table";
                default -> null;
            };
            if (block != null) put(b, x, y, z, block);
        }
        var spec = new SchematicProbe.Spec("Twin-cottage", 7, 6, 7, b);
        check(bill(spec).equals(Map.of("sandstone", 91, "spruce_planks", 32, "spruce_log", 18, "crafting_table", 1)),
                "Changed cottage " + bill(spec));
        return spec;
    }

    /** The two 3x2 strips of roof that nobody finished, at Y=5, X=2..4, Z=0..1 and 5..6. */
    static Set<BlockPos> cottageGaps() {
        var gaps = new HashSet<BlockPos>();
        for (int x = 2; x <= 4; x++) for (int z : new int[]{0, 1, 5, 6}) gaps.add(new BlockPos(x, 5, z));
        return gaps;
    }

    static Map<BlockPos, String> cottageStanding() {
        var spec = cottage();
        var standing = new LinkedHashMap<>(spec.blocks());
        standing.keySet().removeAll(cottageGaps());
        check(standing.size() == COTTAGE_STANDING, "Expected 130 standing cells of the cottage, have " + standing.size());
        return standing;
    }

    // ---- The lodge: 26 wide, 14 deep, 13 high. Walls stand at X=2..23, Z=1..12 under a roof that hangs over on every side. ----

    private static final int WEST = 2, EAST = 23, NORTH = 1, SOUTH = 12, BELT = 4, PLATE = 7;
    private static final Set<Integer> LONG_POSTS = Set.of(2, 7, 11, 14, 18, 23), SHORT_POSTS = Set.of(1, 5, 8, 12);

    private static boolean ring(int x, int z) { return x == WEST || x == EAST || z == NORTH || z == SOUTH; }
    private static boolean post(int x, int z) {
        return (z == NORTH || z == SOUTH) && LONG_POSTS.contains(x) || (x == WEST || x == EAST) && SHORT_POSTS.contains(z);
    }
    private static boolean chimney(int x, int z) { return z == SOUTH && (x == 12 || x == 13); }
    /** The bays at both ends of the front have their panes one block behind the face of the wall. */
    private static boolean recessed(int x) { return x >= 3 && x <= 6 || x >= 19 && x <= 22; }

    static SchematicProbe.Spec lodge() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = WEST; x <= EAST; x++) for (int z = NORTH; z <= SOUTH; z++) {
            put(b, x, 0, z, ring(x, z) ? "stone_bricks" : "spruce_planks");
            if (!ring(x, z)) continue;
            for (int y = 1; y < PLATE; y++) put(b, x, y, z, wall(x, y, z));
        }
        // Panes, jambs and headers of the recessed windows. The opening in front of the panes stays free.
        for (int y : new int[]{2, 5, 6}) for (int x = WEST + 1; x < EAST; x++) {
            boolean pane = recessed(x) && (y != 2 || x != 3 && x != 6 && x != 19 && x != 22);
            if (pane) {
                b.remove(new BlockPos(x, y, NORTH));
                put(b, x, y, NORTH + 1, "glass");
                if (y == 2) put(b, x, 1, NORTH + 1, "spruce_planks"); // The sill.
            }
        }
        for (int y : new int[]{5, 6}) for (int x : new int[]{7, 18}) put(b, x, y, NORTH + 1, "spruce_log[axis=y]");
        // A double door in front, a single one towards the cottage.
        door(b, 12, NORTH, "south", "right");
        door(b, 13, NORTH, "south", "left");
        door(b, EAST, 6, "west", "left");
        // The workshop.
        put(b, 4, 1, 11, "crafting_table");
        for (int x : new int[]{5, 6}) put(b, x, 1, 11, "furnace[facing=north,lit=false]");
        for (int x : new int[]{8, 15}) {
            put(b, x, 1, 11, "chest[facing=north,type=left,waterlogged=false]");
            put(b, x + 1, 1, 11, "chest[facing=north,type=right,waterlogged=false]");
        }
        // Wall plates carry the lowest course. Every higher course lies on a purlin.
        for (int x = WEST; x <= EAST; x++) for (int z : new int[]{NORTH, SOUTH}) put(b, x, PLATE, z, "spruce_log[axis=x]");
        for (int k = 0; k < 3; k++) for (int x = WEST + 1; x < EAST; x++) for (int z : new int[]{k + 2, 11 - k})
            put(b, x, PLATE + 1 + k, z, "spruce_log[axis=x]");
        for (int x : new int[]{WEST, EAST}) for (int y = PLATE; y <= PLATE + 3; y++)
            for (int z = Math.max(2, y - PLATE + 1); z <= Math.min(11, 12 - (y - PLATE)); z++)
                if (y == PLATE || z < 6 || z > 7) put(b, x, y, z, "stone_bricks"); // The gables, each with an open vent.
        for (int x = 0; x < 26; x++) for (int k = 0; k < 4; k++) {
            put(b, x, PLATE + k, k, k == 0 ? "spruce_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]" : "spruce_planks");
            put(b, x, PLATE + k, 13 - k, k == 0 && x >= 8 && x <= 17
                    ? "spruce_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]" : "spruce_planks");
        }
        for (int x = 1; x < 25; x++) for (int z = 4; z <= 9; z++)
            put(b, x, PLATE + 4, z, (x == 1 || x == 24) && z != 4 && z != 9 ? "spruce_slab[type=bottom,waterlogged=false]" : "spruce_planks");
        for (int y = 1; y <= 12; y++) for (int x : new int[]{12, 13}) put(b, x, y, SOUTH, "stone_bricks");
        var spec = new SchematicProbe.Spec("Twin-lodge", 26, 13, 14, b);
        check(targets(spec) == LODGE_TARGETS, "Changed lodge " + bill(spec));
        return spec;
    }

    private static String wall(int x, int y, int z) {
        if (chimney(x, z)) return "stone_bricks";
        if (post(x, z)) return "spruce_log[axis=y]";
        if (y == BELT) return "stone_bricks";
        boolean side = x == WEST || x == EAST;
        if (y > BELT) {
            // Broad panes upstairs. The two bays nearest the back of each side stay closed.
            return side && z >= 9 ? "stone_bricks" : "glass";
        }
        boolean middle = side ? z == 3 || z == 10 : x == 4 || x == 5 || x == 9 || x == 16 || x == 20 || x == 21;
        return y == 2 && middle ? "glass" : "spruce_planks";
    }

    private static void door(Map<BlockPos, String> b, int x, int z, String facing, String hinge) {
        for (int y = 1; y <= 2; y++) put(b, x, y, z, "spruce_door[facing=" + facing + ",half=" + (y == 1 ? "lower" : "upper")
                + ",hinge=" + hinge + ",open=false,powered=false]");
    }

    /** Lower cells that were still open: the floor and wall over the bad ground, two recessed panes, doors and chests. */
    static Set<BlockPos> lodgeGaps() {
        var gaps = new HashSet<BlockPos>();
        for (int x = 20; x <= 22; x++) {
            for (int z = 1; z <= 2; z++) gaps.add(new BlockPos(x, 0, z));
            for (int y = 1; y <= 3; y++) gaps.add(new BlockPos(x, y, 1));
        }
        for (int x : new int[]{4, 5, 20, 21}) gaps.add(new BlockPos(x, 2, 2));
        for (var e : lodge().blocks().entrySet())
            if (e.getValue().contains("_door") || e.getValue().contains("chest")) gaps.add(e.getKey());
        return gaps;
    }

    /** The lowest cells first, row by row from the back, the way the crew's own order fills them. */
    static Map<BlockPos, String> lodgeStanding() {
        var spec = lodge();
        var gaps = lodgeGaps();
        var standing = new LinkedHashMap<BlockPos, String>();
        spec.blocks().entrySet().stream().filter(e -> !gaps.contains(e.getKey()))
                .sorted(Comparator.comparingInt((Map.Entry<BlockPos, String> e) -> e.getKey().getY())
                        .thenComparingInt(e -> -e.getKey().getZ()).thenComparingInt(e -> e.getKey().getX()))
                .limit(LODGE_STANDING).forEach(e -> standing.put(e.getKey(), e.getValue()));
        check(standing.size() == LODGE_STANDING, "Expected 476 standing cells of the lodge, have " + standing.size());
        return standing;
    }

    // ---- Counting ----

    /** The upper half of a door comes with the lower one. It is no block of its own on the bill. */
    static boolean target(String state) { return !state.contains("half=upper"); }

    static int targets(SchematicProbe.Spec spec) { return (int) spec.blocks().values().stream().filter(TwinPlans::target).count(); }

    static Map<String, Integer> bill(SchematicProbe.Spec spec) { return bill(spec, Map.of()); }

    /** What the crew still has to pay for with the given cells standing. */
    static Map<String, Integer> bill(SchematicProbe.Spec spec, Map<BlockPos, String> standing) {
        var bill = new TreeMap<String, Integer>();
        for (var e : spec.blocks().entrySet()) if (target(e.getValue()) && !standing.containsKey(e.getKey()))
            bill.merge(id(e.getValue()), 1, Integer::sum);
        return bill;
    }

    static List<BlockPos> open(SchematicProbe.Spec spec, Map<BlockPos, String> standing) {
        var open = new ArrayList<BlockPos>();
        for (var e : spec.blocks().entrySet()) if (target(e.getValue()) && !standing.containsKey(e.getKey())) open.add(e.getKey());
        return open;
    }

    static String id(String state) { return state.replaceFirst("^minecraft:", "").replaceFirst("\\[.*", ""); }

    private static void put(Map<BlockPos, String> b, int x, int y, int z, String state) {
        b.put(new BlockPos(x, y, z), "minecraft:" + state);
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
