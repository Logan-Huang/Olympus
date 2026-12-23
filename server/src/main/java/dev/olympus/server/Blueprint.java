package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** A bounded, local shelter. The north-west corner is (0,0,0), with ground immediately below y=0. */
final class Blueprint {
    static final int MAX_SIDE = 16;
    static final int MAX_ESTATE_BLOCKS = 768;
    static final int MAX_ESTATE_TOP = 11;
    static final int MAX_BLOCKS = MAX_SIDE * MAX_SIDE + 8 * (MAX_SIDE - 1);

    enum Role { WALL, ROOF, DOOR, LIGHT, FOUNDATION, POST, WINDOW, TRIM, LADDER, RAILING }
    record Block(int x, int y, int z, String item, Role role) {
        private Cell cell() { return new Cell(x, y, z); }
    }
    private record Cell(int x, int y, int z) {}

    private final int width;
    private final int depth;
    private final List<Block> blocks;
    private final Block door;
    private final Block light;
    private final Map<String, Integer> materials;
    private final Map<Block, List<Block>> supports;
    private final boolean house;
    private final boolean auto;
    private final boolean imported;

    /** Generated plans can adapt their palette. Imported timber frames require exact stock. */
    static Blueprint house(String style, int width, int depth, String wood, int turns) {
        if (!HouseStyle.accepts(style, width, depth, wood, turns)) {
            throw new IllegalArgumentException("Invalid house profile, dimensions or palette");
        }
        var blocks = HouseStyle.generate(style, width, depth, wood);
        if (depth == 7 && (width == 7 || width == 11) && !style.equals("watchtower") && !StudioHouses.STYLES.contains(style))
            blocks = HighHall.raise(width, depth, blocks);
        if (width == BayHouse.WIDTH && BayHouse.spires(style)) blocks = HighHall.crown(blocks);
        var plan = new Blueprint(width, depth, blocks, true, turns == -1);
        return turns > 0 ? plan.rotate(turns) : plan;
    }

    static Blueprint sandHouse(List<Block> cells, int turns) {
        var plan = new Blueprint(7, 7, cells, true, turns == -1);
        return turns > 0 ? plan.rotate(turns) : plan;
    }

    static Blueprint cottage(String style, int width, int depth, String wood, int turns) {
        if (!Cottage.supported(style, width, depth)) return house(style, width, depth, wood, turns);
        if (!HouseStyle.accepts(style, width, depth, wood, turns))
            throw new IllegalArgumentException("Invalid cottage dimensions or palette");
        var plan = new Blueprint(width, depth, Cottage.generate(style, width, wood), true, turns == -1);
        return turns > 0 ? plan.rotate(turns) : plan;
    }

    boolean house() { return house; }

    boolean raised() { return raised; }
    private final boolean raised;
    private final int surveyTop;
    int surveyTop() { return surveyTop; }
    Blueprint raiseHome() {
        if (raised) return this;
        if (!house || imported || tower() || !(width == 7 && depth == 7 || BayHouse.dimensions(width, depth)))
            throw new IllegalArgumentException("Expected a generated home");
        var layout = new BuildLayout(this, false);
        var local = layout.local();
        return new Blueprint(width, depth, HighHall.raise(local.width, local.depth, local.blocks)
                .stream().map(layout::world).toList(), true, auto);
    }
    boolean imported() { return imported; }

    static Blueprint framed(int width, int depth, List<Block> blocks) {
        if (width < 5 || depth < 5 || width > 7 || depth > 7 || blocks.stream().anyMatch(b ->
                b.y < 0 || b.role == Role.LADDER || b.role == Role.RAILING || b.role == Role.POST && b.y > 2))
            throw new IllegalArgumentException("Unsupported timber frame");
        return new Blueprint(width, depth, blocks, true, false, true);
    }
    boolean automatic() { return auto; }
    Blueprint withOrientationOf(Blueprint source) {
        return auto == source.auto ? this : new Blueprint(width, depth, blocks, house, source.auto, imported);
    }
    boolean lodge() { return house && ForestLodge.dimensions(width, depth); }

    boolean galleries() { return house && (lodge() || BayHouse.dimensions(width, depth)); }

    Blueprint litColumns(java.util.Set<Integer> columns) {
        if (!galleries()) throw new IllegalArgumentException("Expected a covered gallery");
        return new Blueprint(width, depth, blocks.stream().filter(b -> b.role != Role.LIGHT
                || columns.contains(column(b))).toList(), true, false);
    }

    boolean tower() { return materials.containsKey("ladder"); }

    static Blueprint receipt(int width, int depth, List<Block> blocks) {
        boolean house = blocks.stream().anyMatch(b -> b.role == Role.POST);
        return new Blueprint(width, depth, blocks, house, false);
    }

    Blueprint onFootings(List<Block> footings) {
        if (!house || footings.size() > HouseEnvelope.MAX_FILLS || footings.stream().anyMatch(b -> b.role != Role.FOUNDATION)) {
            throw new IllegalArgumentException("Invalid foundation");
        }
        var placed = new ArrayList<>(blocks);
        placed.addAll(footings);
        return new Blueprint(width, depth, placed, true, false, imported);
    }

    static Blueprint starter(String wood) {
        return starter(wood, true);
    }

    static Blueprint starter(String wood, boolean lit) {
        return starter(3, 4, wood, 0, lit);
    }

    static Blueprint starter(int width, int depth, String wood, int quarterTurns) {
        return starter(width, depth, wood, quarterTurns, true);
    }

    static Blueprint starter(int width, int depth, String wood, int quarterTurns, boolean lit) {
        checkSize(width, depth);
        if (!CraftPlan.woods().contains(wood)) throw new IllegalArgumentException("Unknown wood species");
        var blocks = new ArrayList<Block>();
        int entrance = width / 2;
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                if (z == 0 && x == entrance) {
                    blocks.add(new Block(x, 0, z, wood + "_door", Role.DOOR));
                } else if (z == 0 || z == depth - 1 || x == 0 || x == width - 1) {
                    for (int y = 0; y < 2; y++) blocks.add(new Block(x, y, z, wood + "_planks", Role.WALL));
                }
                blocks.add(new Block(x, 2, z, wood + "_planks", Role.ROOF));
            }
        }
        if (lit) {
            int x = depth == 3 ? 1 : entrance;
            blocks.add(new Block(x, 0, depth - 2, "torch", Role.LIGHT));
        }
        return new Blueprint(width, depth, blocks).rotate(quarterTurns);
    }

    private static void checkSize(int width, int depth) {
        if (width < 3 || depth < 3 || width > MAX_SIDE || depth > MAX_SIDE || (width == 3 && depth == 3)) {
            throw new IllegalArgumentException("Expected sides 3–16 and at least two interior floor cells");
        }
    }

    /** The imported order is untrusted. Rebuild the structure and its placement dependencies locally. */
    Blueprint(int width, int depth, List<Block> requested) {
        this(width, depth, requested, false, false);
    }

    private Blueprint(int width, int depth, List<Block> requested, boolean house, boolean auto) {
        this(width, depth, requested, house, auto, false);
    }

    private Blueprint(int width, int depth, List<Block> requested, boolean house, boolean auto, boolean imported) {
        checkSize(width, depth);
        boolean lodge = house && ForestLodge.dimensions(width, depth);
        boolean bay = house && BayHouse.dimensions(width, depth);
        boolean loft = house && !imported && width == 7 && depth == 7
                && requested.stream().anyMatch(b -> b.role == Role.WINDOW && b.y == 3);
        if (requested.size() > (lodge || bay ? MAX_ESTATE_BLOCKS : MAX_BLOCKS)) throw new IllegalArgumentException("Too many blocks");
        this.house = house;
        this.auto = auto;
        this.imported = imported;
        this.width = width;
        this.depth = depth;
        var occupied = new HashMap<Cell, Block>();
        var counts = new TreeMap<String, Integer>();
        Block entrance = null;
        Block torch = null;
        String shell = null;
        for (var b : requested) {
            if (b.x < 0 || b.x >= width || b.z < 0 || b.z >= depth || b.y < (house ? -1 : 0) || b.y > (lodge || bay ? MAX_ESTATE_TOP : house && !imported && width == 7 && depth == 7 ? 6 : house ? 5 : 2)) {
                throw new IllegalArgumentException("Block outside local bounds");
            }
            int edges = (b.x == 0 || b.x == width - 1 ? 1 : 0) + (b.z == 0 || b.z == depth - 1 ? 1 : 0);
            boolean stoneCorner = house && !imported && width == 7 && depth == 7 && edges == 2
                    && b.y >= 0 && b.y < 2 && b.role == Role.POST && SandHouse.stone(b.item);
            if (stoneCorner) shell = b.item;
            boolean valid = lodge || bay || loft || stoneCorner || (house ? HouseEnvelope.valid(b, edges, entrance == null) : switch (b.role) {
                case DOOR -> entrance == null && b.y == 0 && edges == 1 && isWood(b.item, "_door");
                case WALL -> b.y < 2 && edges > 0 && isWood(b.item, "_planks");
                case LIGHT -> torch == null && b.y == 0 && edges == 0 && b.item.equals("torch");
                case ROOF -> b.y == 2 && isWood(b.item, "_planks");
                default -> false;
            });
            if (!valid) throw new IllegalArgumentException("Invalid shelter block");
            occupy(occupied, b.cell(), b);
            if (b.role == Role.LIGHT) torch = b;
            if (b.role == Role.DOOR) {
                entrance = b;
                occupy(occupied, new Cell(b.x, 1, b.z), b);
            }
            counts.merge(b.item, 1, Integer::sum);
        }
        // Each admitted cell belongs to the perimeter, roof or one optional interior light.
        int required = width * depth + 2 * (2 * width + 2 * depth - 4);
        if (house) {
            // A sandstone post identifies a single-material bill, including on journal restore.
            if (shell != null) for (var b : requested) {
                if (b.role != Role.FOUNDATION && b.role != Role.DOOR && !shell.equals(b.item))
                    throw new IllegalArgumentException("Mixed sandstone house materials");
            }
            if (lodge && entrance != null) ForestLodge.check(width, depth, requested, entrance);
            else if ((bay || loft) && entrance != null) BayHouse.check(width, depth, requested, entrance);
            else HouseEnvelope.check(width, depth, requested, entrance);
        } else if (entrance == null || occupied.size() != required + (torch == null ? 0 : 1)) {
            throw new IllegalArgumentException("Incomplete roof, walls or doorway");
        }
        door = entrance;
        light = torch;
        surveyTop = house ? Math.max(lodge ? 7 : 5, requested.stream().mapToInt(Block::y).max().orElseThrow()) : 2;
        raised = house && (bay || lodge || width == 7 && depth == 7)
                && !occupied.containsKey(new Cell(width / 2, 2, depth / 2));
        if (imported && raised) throw new IllegalArgumentException("Unsupported timber frame");
        materials = Map.copyOf(counts);
        // Work from the back to the entrance, installing the door last so workers can leave.
        blocks = requested.stream().sorted(Comparator.comparingInt(Blueprint::layer)
                .thenComparingInt(this::row).thenComparingInt(this::column)).toList();
        supports = connections(blocks);
    }

    private static boolean isWood(String item, String suffix) {
        return item.endsWith(suffix) && CraftPlan.woods().contains(item.substring(0, item.length() - suffix.length()));
    }

    private static void occupy(Map<Cell, Block> occupied, Cell cell, Block block) {
        if (occupied.putIfAbsent(cell, block) != null) throw new IllegalArgumentException("Overlapping blocks");
    }

    private static int layer(Block b) {
        return switch (b.role) {
            case LIGHT -> b.y == 0 ? -1 : b.y;
            case DOOR -> 3;
            case LADDER -> 6;
            default -> b.y;
        };
    }

    private int row(Block b) {
        if (door.z == 0) return depth - 1 - b.z;
        if (door.z == depth - 1) return b.z;
        return door.x == 0 ? width - 1 - b.x : b.x;
    }

    private int column(Block b) {
        if (door.z == 0) return b.x;
        if (door.z == depth - 1) return width - 1 - b.x;
        return door.x == 0 ? depth - 1 - b.z : b.z;
    }

    private static Map<Block, List<Block>> connections(List<Block> order) {
        var earlier = new HashMap<Cell, Block>();
        var result = new HashMap<Block, List<Block>>();
        for (Block b : order) {
            var neighbors = new ArrayList<Block>();
            if (b.y > 0) {
                for (Cell cell : List.of(new Cell(b.x, b.y - 1, b.z),
                        new Cell(b.x - 1, b.y, b.z), new Cell(b.x + 1, b.y, b.z),
                        new Cell(b.x, b.y, b.z - 1), new Cell(b.x, b.y, b.z + 1))) {
                    var support = earlier.get(cell);
                    if (support != null) neighbors.add(support);
                }
                if (neighbors.isEmpty()) throw new IllegalArgumentException("Unsupported placement");
            }
            result.put(b, List.copyOf(neighbors));
            if (b.role != Role.WINDOW && b.role != Role.DOOR && b.role != Role.LIGHT
                    && b.role != Role.LADDER && b.role != Role.RAILING) earlier.put(b.cell(), b);
        }
        return Map.copyOf(result);
    }

    Blueprint rotate(int quarterTurns) {
        Blueprint result = this;
        for (int i = 0; i < Math.floorMod(quarterTurns, 4); i++) {
            var rotated = new ArrayList<Block>();
            for (Block b : result.blocks) {
                rotated.add(new Block(result.depth - 1 - b.z, b.y, b.x, b.item, b.role));
            }
            result = new Blueprint(result.depth, result.width, rotated, house, false, imported);
        }
        return result;
    }

    /** Assign actual planks to the solid cells. One door item still occupies two cells. */
    Blueprint withPlanks(Map<String, Integer> stock) {
        var available = new TreeMap<>(stock);
        var resolved = new ArrayList<Block>();
        for (var b : blocks) {
            if (b.role != Role.WALL && b.role != Role.ROOF) {
                resolved.add(b);
                continue;
            }
            String item = b.item;
            if (available.getOrDefault(item, 0) < 1) {
                item = available.entrySet().stream().filter(e -> e.getValue() > 0 && isWood(e.getKey(), "_planks"))
                        .map(Map.Entry::getKey).findFirst().orElseThrow(() -> new IllegalArgumentException("Not enough planks"));
            }
            available.merge(item, -1, Integer::sum);
            resolved.add(new Block(b.x, b.y, b.z, item, b.role));
        }
        return new Blueprint(width, depth, resolved);
    }

    int width() { return width; }
    int depth() { return depth; }
    List<Block> blocks() { return blocks; }
    Block door() { return door; }
    Block light() { return light; }
    Map<String, Integer> materials() { return materials; }

    /** An empty list requires ground support. Otherwise any one earlier neighbor is sufficient. */
    List<Block> supports(Block block) {
        var choices = supports.get(block);
        if (choices == null) throw new IllegalArgumentException("Block is not part of this blueprint");
        return choices;
    }

    DesignPlan plan(Map<String, Integer> stock, boolean hasTable, boolean hasFurnace) {
        return DesignPlan.prepare(this, stock, hasTable, hasFurnace);
    }

    static Blueprint fromJson(String json) { return BlueprintJson.decode(json); }
    String toJson() { return BlueprintJson.encode(this); }
}
