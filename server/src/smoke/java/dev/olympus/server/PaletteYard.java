package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exhibits for the palette yard: every shape of the shared block table in every orientation a design may choose, each with the
 * neighbours it hangs on and with room for a body beside it. One case is one small drawing.
 */
final class PaletteYard {
    static final List<String> CASES = List.of("stairs", "roofs", "slabs", "pillars", "doors", "gates", "trapdoors", "panes",
            "lights", "furniture", "machines", "signs", "garden", "pots", "soils", "copper", "stacks", "buttons", "field");
    private static final String HOLD = "minecraft:stone_bricks";
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /** One cell of the drawing that is under test. Cells without a label only hold something up. */
    record Exhibit(String shape, BlockPos at, String state) {}

    private final Map<BlockPos, String> blocks = new LinkedHashMap<>();
    private final List<Exhibit> exhibits = new ArrayList<>();
    private int column, row, depth, width, height;
    private BlockPos corner = BlockPos.ZERO;

    static PaletteYard of(String name) {
        var yard = new PaletteYard();
        yard.lay(name);
        return yard;
    }

    /** As Astra writes a garden: the lowest layer is the ground, left as it is, and the exhibits stand on it. */
    SchematicProbe.Spec spec(String name) {
        int length = row + depth;
        var cells = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < width; x++) for (int z = 0; z < length; z++) cells.put(new BlockPos(x, 0, z), "minecraft:structure_void");
        blocks.forEach((at, state) -> cells.put(at.above(), state));
        return new SchematicProbe.Spec("Yard-" + name, width, height + 1, length, cells);
    }
    List<Exhibit> exhibits() { return exhibits; }

    /** Open the next plot, one free cell to the last one on every side. */
    private PaletteYard plot(int w, int l) {
        if (column > 0 && column + w > 23) {
            column = 0;
            row += depth + 2;
            depth = 0;
        }
        corner = new BlockPos(column, 0, row);
        column += w + 2;
        depth = Math.max(depth, l);
        width = Math.max(width, corner.getX() + w);
        return this;
    }

    private PaletteYard hold(int x, int y, int z) { return hold(x, y, z, HOLD); }
    private PaletteYard hold(int x, int y, int z, String state) {
        blocks.put(corner.offset(x, y, z), full(state));
        height = Math.max(height, y + 1);
        return this;
    }

    private PaletteYard show(String shape, int x, int y, int z, String state) {
        hold(x, y, z, state);
        exhibits.add(new Exhibit(shape, corner.offset(x, y, z), full(state)));
        return this;
    }

    private static String full(String state) { return state.startsWith("minecraft:") ? state : "minecraft:" + state; }

    private void lay(String name) {
        switch (name) {
            case "stairs" -> {
                for (var f : SIDES) {
                    plot(1, 1).show("stairs bottom", 0, 0, 0, stairs(f, "bottom"));
                    // Against the upper half of a wall, as under an eave.
                    var out = f.getOpposite();
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("stairs top on a wall", 1 + out.getStepX(), 1, 1 + out.getStepZ(), stairs(f, "top"));
                    // Under a floor that is there already.
                    plot(3, 2).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).hold(2, 2, 0).hold(1, 2, 1).hold(2, 2, 1)
                            .show("stairs top under a floor", 2, 1, 1, stairs(f, "top"));
                }
            }
            case "roofs" -> {
                for (String half : new String[]{"bottom", "top"}) for (boolean inward : new boolean[]{true, false}) {
                    // On the ground, or upside down round a core, as under a chimney cap.
                    boolean top = half.equals("top");
                    plot(4, 4);
                    if (top) for (int y = 0; y < 2; y++) for (int x = 1; x < 3; x++) for (int z = 1; z < 3; z++) hold(x, y, z);
                    for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) if (x % 3 == 0 || z % 3 == 0) {
                        var f = z == 0 ? Direction.SOUTH : z == 3 ? Direction.NORTH : x == 0 ? Direction.EAST : Direction.WEST;
                        show("stair ring " + half + (inward ? " inward" : " outward"), x, top ? 1 : 0, z, stairs(inward ? f : f.getOpposite(), half));
                    }
                }
                // A small gable with its eaves: courses of stairs that climb to a ridge, upside-down stairs below them.
                plot(7, 4);
                for (int z = 0; z < 4; z++) {
                    for (int y = 0; y < 2; y++) { hold(1, y, z); hold(5, y, z); }
                    show("eave", 0, 1, z, stairs(Direction.EAST, "top"));
                    show("eave", 6, 1, z, stairs(Direction.WEST, "top"));
                    for (int i = 0; i < 3; i++) {
                        show("roof course", i, 2 + i, z, stairs(Direction.EAST, "bottom"));
                        show("roof course", 6 - i, 2 + i, z, stairs(Direction.WEST, "bottom"));
                    }
                    show("ridge", 3, 5, z, "stone_brick_slab[type=bottom]");
                }
            }
            case "slabs" -> {
                for (int i = 0; i < 2; i++) {
                    plot(3, 3).hold(0, 0, 0).hold(0, 1, 0);
                    for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) if (x + z > 0) show("slab floor top", x, 1, z, "oak_slab[type=top]");
                    plot(3, 3).hold(0, 0, 0).hold(0, 1, 0);
                    for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) if (x + z > 0) show("slab floor bottom", x, 1, z, "oak_slab[type=bottom]");
                }
                plot(3, 1);
                for (int x = 0; x < 3; x++) show("slab bottom", x, 0, 0, "oak_slab[type=bottom]");
                plot(3, 1);
                for (int x = 0; x < 3; x++) show("slab double", x, 0, 0, "oak_slab[type=double]");
                plot(3, 1);
                for (int x = 0; x < 3; x++) show("slab top on the ground", x, 0, 0, "oak_slab[type=top]");
                plot(4, 1).hold(0, 0, 0).hold(0, 1, 0);
                for (int x = 1; x < 4; x++) show("slab double in the air", x, 1, 0, "oak_slab[type=double]");
                // Half on half, as in a fine ramp.
                plot(4, 1);
                for (int x = 0; x < 4; x++) show("slab ramp", x, x / 2, 0, "oak_slab[type=" + (x % 2 == 0 ? "bottom" : "top") + "]");
            }
            case "pillars" -> {
                for (String log : new String[]{"oak_log", "stripped_spruce_log", "quartz_pillar"}) {
                    for (var axis : Direction.Axis.values())
                        plot(1, 1).show("pillar " + axis + " on the ground", 0, 0, 0, log + "[axis=" + axis + "]");
                    // A frame: two posts and a beam each way.
                    plot(4, 4);
                    for (int y = 0; y < 3; y++) { show("post", 0, y, 0, log + "[axis=y]"); show("post", 3, y, 0, log + "[axis=y]"); show("post", 0, y, 3, log + "[axis=y]"); }
                    for (int i = 1; i < 3; i++) { show("beam x", i, 2, 0, log + "[axis=x]"); show("beam z", 0, 2, i, log + "[axis=z]"); }
                }
                for (var axis : Direction.Axis.values()) plot(1, 1).show("hay " + axis, 0, 0, 0, "hay_block[axis=" + axis + "]");
                for (var axis : Direction.Axis.values()) plot(1, 1).show("bone " + axis, 0, 0, 0, "bone_block[axis=" + axis + "]");
            }
            case "doors" -> {
                for (String door : new String[]{"oak_door", "waxed_copper_door"}) for (var f : SIDES) for (String hinge : new String[]{"left", "right"})
                    for (boolean open : new boolean[]{false, true}) door(door, f, hinge, open);
                for (var f : SIDES) for (String hinge : new String[]{"left", "right"}) door("iron_door", f, hinge, false);
                for (var f : SIDES) pair("spruce_door", f);
            }
            case "gates" -> {
                for (var f : SIDES) for (boolean open : new boolean[]{false, true}) {
                    boolean along = f.getAxis() == Direction.Axis.Z;
                    plot(along ? 3 : 1, along ? 1 : 3);
                    show("fence", 0, 0, 0, "oak_fence");
                    show("fence", along ? 2 : 0, 0, along ? 0 : 2, "oak_fence");
                    show(open ? "gate open" : "gate shut", along ? 1 : 0, 0, along ? 0 : 1, "oak_fence_gate[facing=" + f + ",open=" + open + "]");
                }
                plot(4, 4);
                for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) if (x % 3 == 0 || z % 3 == 0) {
                    if (x == 1 && z == 0) show("gate in a pen", x, 0, z, "spruce_fence_gate[facing=north,open=false]");
                    else show("fence", x, 0, z, "spruce_fence");
                }
            }
            case "trapdoors" -> {
                for (String trap : new String[]{"oak_trapdoor", "iron_trapdoor"}) for (var f : SIDES) for (boolean open : new boolean[]{false, true}) {
                    if (open && trap.startsWith("iron")) continue;
                    String state = "[facing=" + f + ",open=" + open + ",half=";
                    plot(1, 1).show("trapdoor bottom" + (open ? " open" : ""), 0, 0, 0, trap + state + "bottom]");
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("trapdoor top" + (open ? " open" : ""), 1 + f.getStepX(), 1, 1 + f.getStepZ(), trap + state + "top]");
                    // A shutter beside a window: its hinge is on the wall behind it.
                    if (open) plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("shutter", 1 + f.getStepX(), 1, 1 + f.getStepZ(), trap + state + "bottom]");
                }
            }
            case "panes" -> {
                for (String pane : new String[]{"glass_pane", "iron_bars", "cobblestone_wall", "oak_fence", "blue_stained_glass_pane", "nether_brick_fence", "waxed_copper_bars"}) {
                    plot(3, 3);
                    for (int i = 0; i < 3; i++) { show(pane, i, 0, 0, pane); show(pane, 0, 1, i, pane); if (i > 0) show(pane, 0, 0, i, pane); }
                }
                // A window with a frame round it.
                plot(5, 1);
                for (int x = 0; x < 5; x++) for (int y = 0; y < 4; y++)
                    if (x % 4 == 0 || y % 3 == 0) hold(x, y, 0); else show("window", x, y, 0, "glass_pane");
            }
            case "lights" -> {
                for (String torch : new String[]{"torch", "soul_torch", "redstone_torch"}) {
                    plot(1, 1).show("torch", 0, 0, 0, torch);
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1);
                    for (var f : SIDES) show("wall torch", 1 + f.getStepX(), 1, 1 + f.getStepZ(), (torch.equals("torch") ? "" : torch.replace("torch", "")) + "wall_torch[facing=" + f + "]");
                }
                for (String lantern : new String[]{"lantern", "soul_lantern", "waxed_copper_lantern"}) {
                    plot(1, 1).show("lantern", 0, 0, 0, lantern);
                    plot(4, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).hold(2, 2, 0, "oak_slab[type=bottom]").hold(3, 2, 0, "oak_slab[type=double]");
                    for (int x = 1; x < 4; x++) show("lantern hanging", x, 1, 0, lantern + "[hanging=true]");
                    // A chandelier: chain from the beam, lantern below it.
                    plot(3, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(0, 3, 0).hold(1, 3, 0).hold(2, 3, 0)
                            .show("chain y", 2, 2, 0, "iron_chain[axis=y]").show("lantern on a chain", 2, 1, 0, lantern + "[hanging=true]");
                }
                plot(5, 1).hold(0, 0, 0).hold(0, 1, 0).hold(4, 0, 0).hold(4, 1, 0);
                for (int x = 1; x < 4; x++) show("chain x", x, 1, 0, "iron_chain[axis=x]");
                plot(1, 5).hold(0, 0, 0).hold(0, 1, 0).hold(0, 0, 4).hold(0, 1, 4);
                for (int z = 1; z < 4; z++) show("chain z", 0, 1, z, "iron_chain[axis=z]");
                for (var f : SIDES) for (boolean lit : new boolean[]{true, false})
                    plot(1, 1).show(lit ? "campfire" : "campfire out", 0, 0, 0, "campfire[facing=" + f + ",lit=" + lit + "]");
                plot(3, 3).hold(1, 0, 1).hold(1, 1, 1);
                for (var f : SIDES) show("ladder", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "ladder[facing=" + f + "]");
                for (var f : Direction.values()) rod("end_rod", f);
                for (var f : Direction.values()) rod("waxed_lightning_rod", f);
            }
            case "furniture" -> {
                for (var f : SIDES) {
                    boolean along = f.getAxis() == Direction.Axis.X;
                    plot(along ? 2 : 1, along ? 1 : 2);
                    boolean first = f.getStepX() + f.getStepZ() > 0;
                    show("bed", first || !along ? 0 : 1, 0, first || along ? 0 : 1, "red_bed[facing=" + f + ",part=foot]");
                    hold(first || !along ? f.getStepX() : 0, 0, first || along ? f.getStepZ() : 0, "red_bed[facing=" + f + ",part=head]");
                }
                plot(2, 1).show("straw bed", 0, 0, 0, "straw_bed[facing=east,part=foot]").hold(1, 0, 0, "straw_bed[facing=east,part=head]");
                for (var f : SIDES) {
                    plot(1, 1).show("chest", 0, 0, 0, "chest[facing=" + f + "]");
                    plot(1, 1).show("furnace", 0, 0, 0, "furnace[facing=" + f + "]");
                    plot(1, 1).show("chiseled bookshelf", 0, 0, 0, "chiseled_bookshelf[facing=" + f + "]");
                    plot(1, 1).show("lectern", 0, 0, 0, "lectern[facing=" + f + "]");
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("shelf", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "oak_shelf[facing=" + f + "]");
                    // Both halves of a double chest, as the drawing joins them.
                    var right = f.getClockWise();
                    boolean along = f.getAxis() == Direction.Axis.Z, positive = right.getStepX() + right.getStepZ() > 0;
                    plot(along ? 2 : 1, along ? 1 : 2);
                    show("double chest", positive ? 0 : along ? 1 : 0, 0, positive ? 0 : along ? 0 : 1, "chest[facing=" + f + ",type=left]");
                    show("double chest", positive ? right.getStepX() : 0, 0, positive ? right.getStepZ() : 0, "chest[facing=" + f + ",type=right]");
                }
                // Nobody can stand below a block on the ground, so none of these faces down.
                for (var f : Direction.values()) if (f != Direction.DOWN) facing("barrel", f);
                plot(3, 3);
                for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) { hold(x, 0, z, "oak_planks"); show("carpet", x, 1, z, "red_carpet"); }
                plot(3, 1);
                for (int x = 0; x < 3; x++) show("bookshelf", x, 0, 0, "bookshelf");
                plot(1, 1).show("crafting table", 0, 0, 0, "crafting_table");
            }
            case "machines" -> {
                for (var f : SIDES) {
                    for (String b : new String[]{"anvil", "loom", "stonecutter", "smoker", "carved_pumpkin", "white_glazed_terracotta", "decorated_pot", "ender_chest"})
                        plot(1, 1).show(b, 0, 0, 0, b + "[facing=" + f + "]");
                    plot(1, 1).show("grindstone floor", 0, 0, 0, "grindstone[face=floor,facing=" + f + "]");
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("grindstone wall", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "grindstone[face=wall,facing=" + f + "]");
                }
                for (var f : Direction.values()) if (f != Direction.DOWN) facing("shulker_box", f);
                for (var f : Direction.values()) if (f != Direction.DOWN) facing("dispenser", f);
                for (var f : Direction.values()) if (f != Direction.UP) facing("hopper", f);
                for (String b : new String[]{"cauldron", "composter", "enchanting_table", "brewing_stand", "cartography_table", "smithing_table"}) plot(1, 1).show(b, 0, 0, 0, b);
            }
            case "signs" -> {
                for (int r = 0; r < 16; r += 4) {
                    plot(1, 1).show("sign", 0, 0, 0, "oak_sign[rotation=" + r + "]");
                    plot(1, 1).show("banner", 0, 0, 0, "blue_banner[rotation=" + r + "]");
                    plot(2, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).show("hanging sign", 1, 1, 0, "oak_hanging_sign[attached=true,rotation=" + r + "]");
                }
                for (var f : SIDES) {
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1);
                    show("wall sign", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "oak_wall_sign[facing=" + f + "]");
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1);
                    show("wall banner", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "blue_wall_banner[facing=" + f + "]");
                    // A hanging sign on a wall hangs across the face it is fixed to.
                    var side = f.getClockWise();
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1);
                    show("wall hanging sign", 1 + side.getStepX(), 1, 1 + side.getStepZ(), "oak_wall_hanging_sign[facing=" + f + "]");
                }
            }
            case "garden" -> {
                plot(4, 3);
                for (int x = 0; x < 4; x++) for (int z = 0; z < 3; z++) {
                    if (x == 3) { show("path", x, 0, z, "dirt_path"); continue; }
                    show("farmland", x, 0, z, "farmland");
                    show("crop", x, 1, z, new String[]{"wheat", "carrots", "potatoes"}[x]);
                }
                for (String plant : new String[]{"dandelion", "poppy", "short_grass", "fern", "oak_sapling", "azalea", "sweet_berry_bush", "bush", "firefly_bush"})
                    plot(1, 1).show("plant", 0, 0, 0, plant);
                for (String plant : new String[]{"rose_bush", "sunflower", "tall_grass"})
                    plot(1, 1).show("tall plant", 0, 0, 0, plant + "[half=lower]").hold(0, 1, 0, plant + "[half=upper]");
                plot(3, 3).hold(1, 0, 1, "oak_log[axis=y]").hold(1, 1, 1, "oak_log[axis=y]");
                for (var f : SIDES) show("leaves", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "oak_leaves[persistent=true]");
                show("leaves", 1, 2, 1, "oak_leaves[persistent=true]");
                plot(4, 1);
                for (int x = 0; x < 4; x++) for (int y = 0; y < 2; y++) show("hedge", x, y, 0, "azalea_leaves[persistent=true]");
                plot(1, 1).show("moss carpet", 0, 0, 0, "moss_carpet");
                plot(1, 1).hold(0, 0, 0, "sand").show("cactus", 0, 1, 0, "cactus");
                plot(1, 1).show("bamboo", 0, 0, 0, "bamboo");
                for (var f : SIDES) {
                    plot(1, 1).show("big dripleaf", 0, 0, 0, "big_dripleaf[facing=" + f + "]");
                    plot(1, 1).hold(0, 0, 0, "clay").show("small dripleaf", 0, 1, 0, "small_dripleaf[facing=" + f + ",half=lower]").hold(0, 2, 0, "small_dripleaf[facing=" + f + ",half=upper]");
                    plot(3, 3).hold(1, 0, 1, "oak_log[axis=y]").hold(1, 1, 1, "oak_log[axis=y]").show("shelf mushroom", 1 + f.getStepX(), 1, 1 + f.getStepZ(), "shelf_mushroom[facing=" + f + "]");
                }
                plot(1, 1).show("dripstone up", 0, 0, 0, "pointed_dripstone[vertical_direction=up]");
                plot(2, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).show("dripstone down", 1, 1, 0, "pointed_dripstone[vertical_direction=down]");
            }
            case "pots" -> {
                String[] plants = {"poppy", "dandelion", "fern", "oak_sapling", "cactus", "azalea_bush", "red_tulip", "bamboo", "brown_mushroom", "crimson_fungus"};
                plot(1, 1).show("flower pot", 0, 0, 0, "flower_pot");
                for (String plant : plants) plot(1, 1).show("potted plant", 0, 0, 0, "potted_" + plant);
                plot(3, 1);
                for (int x = 0; x < 3; x++) { hold(x, 0, 0); show("potted plant", x, 1, 0, "potted_" + plants[x]); }
            }
            case "soils" -> {
                String[] soils = {"grass_block", "mycelium", "podzol", "coarse_dirt", "rooted_dirt", "mud", "moss_block", "dirt", "clay", "gravel", "sand", "red_sand",
                        "white_concrete_powder", "soul_sand", "crimson_nylium"};
                for (String soil : soils) {
                    plot(2, 1);
                    for (int x = 0; x < 2; x++) show(soil, x, 0, 0, soil);
                }
                plot(3, 3);
                for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) { hold(x, 0, z, "dirt"); show("lawn", x, 1, z, "grass_block"); }
            }
            case "copper" -> {
                int i = 0;
                for (String stage : new String[]{"", "exposed_", "weathered_", "oxidized_", "waxed_", "waxed_exposed_", "waxed_weathered_", "waxed_oxidized_"}) {
                    var f = SIDES[i++ % 4];
                    plot(3, 1).show("copper block", 0, 0, 0, stage + (stage.isEmpty() || stage.equals("waxed_") ? "copper_block" : "copper"))
                            .show("cut copper", 1, 0, 0, stage + "cut_copper").show("copper bulb", 2, 0, 0, stage + "copper_bulb");
                    plot(2, 1).show("copper stairs", 0, 0, 0, stage + "cut_copper_stairs[facing=" + f + ",half=bottom]").show("copper slab", 1, 0, 0, stage + "cut_copper_slab[type=bottom]");
                }
            }
            case "stacks" -> {
                for (int n = 1; n <= 4; n++) for (boolean lit : new boolean[]{false, true})
                    plot(1, 1).show(lit ? "candles lit" : "candles", 0, 0, 0, "red_candle[candles=" + n + ",lit=" + lit + "]");
                for (int n = 1; n <= 8; n++) plot(1, 1).show("snow", 0, 0, 0, "snow[layers=" + n + "]");
                for (var f : SIDES) for (int n = 1; n <= 4; n++) {
                    plot(1, 1).show("petals", 0, 0, 0, "pink_petals[facing=" + f + ",flower_amount=" + n + "]");
                    if (n % 2 == 0) plot(1, 1).show("leaf litter", 0, 0, 0, "leaf_litter[facing=" + f + ",segment_amount=" + n + "]");
                }
            }
            // Without water, so that some of the soil turns back to earth before it is sown.
            case "field" -> {
                plot(8, 8);
                for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) { show("dry farmland", x, 0, z, "farmland"); show("wheat", x, 1, z, "wheat"); }
            }
            case "buttons" -> {
                for (String b : new String[]{"stone_button", "lever"}) for (var f : SIDES) {
                    plot(1, 1).show(b + " floor", 0, 0, 0, b + "[face=floor,facing=" + f + "]");
                    plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show(b + " wall", 1 + f.getStepX(), 1, 1 + f.getStepZ(), b + "[face=wall,facing=" + f + "]");
                    plot(2, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).show(b + " ceiling", 1, 1, 0, b + "[face=ceiling,facing=" + f + "]");
                }
                for (String attachment : new String[]{"floor", "single_wall", "ceiling"}) for (var f : SIDES) {
                    String bell = "bell[attachment=" + attachment + ",facing=" + f + "]";
                    if (attachment.equals("floor")) plot(1, 1).show("bell floor", 0, 0, 0, bell);
                    else if (attachment.equals("ceiling")) plot(2, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).show("bell ceiling", 1, 1, 0, bell);
                    else plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show("bell wall", 1 - f.getStepX(), 1, 1 - f.getStepZ(), bell);
                }
                plot(1, 1).show("pressure plate", 0, 0, 0, "stone_pressure_plate");
                for (var f : Direction.values()) rod("amethyst_cluster", f);
            }
            default -> throw new IllegalArgumentException("No such case: " + name);
        }
        if (row + depth < 1 || width < 1) throw new AssertionError("Empty case " + name);
    }

    private static String stairs(Direction f, String half) { return "stone_brick_stairs[facing=" + f + ",half=" + half + "]"; }

    /** In a frame of four wide, as every door of a house: posts, door, lintel. */
    private void door(String door, Direction f, String hinge, boolean open) {
        boolean along = f.getAxis() == Direction.Axis.Z;
        plot(along ? 3 : 1, along ? 1 : 3);
        for (int y = 0; y < 3; y++) { hold(0, y, 0); hold(along ? 2 : 0, y, along ? 0 : 2); }
        int x = along ? 1 : 0, z = along ? 0 : 1;
        hold(x, 2, z);
        String state = "[facing=" + f + ",hinge=" + hinge + ",open=" + open + ",half=";
        show(door + (open ? " open" : " shut"), x, 0, z, door + state + "lower]").hold(x, 1, z, door + state + "upper]");
    }

    /** Two leaves that open away from each other. */
    private void pair(String door, Direction f) {
        boolean along = f.getAxis() == Direction.Axis.Z;
        plot(along ? 4 : 1, along ? 1 : 4);
        for (int y = 0; y < 3; y++) { hold(0, y, 0); hold(along ? 3 : 0, y, along ? 0 : 3); }
        for (int i = 1; i < 3; i++) {
            int x = along ? i : 0, z = along ? 0 : i;
            hold(x, 2, z);
            // Seen by somebody who enters, the leaf on the left has its hinge on the left.
            boolean left = (f.getClockWise().getStepX() + f.getClockWise().getStepZ() > 0) == (i == 1);
            String state = "[facing=" + f + ",hinge=" + (left ? "left" : "right") + ",open=false,half=";
            show("double door", x, 0, z, door + state + "lower]").hold(x, 1, z, door + state + "upper]");
        }
    }

    /** A block that turns every way, on the ground. */
    private void facing(String block, Direction f) { plot(1, 1).show(block, 0, 0, 0, block + "[facing=" + f + "]"); }

    /** A rod or crystal fixed to the block it points away from. */
    private void rod(String block, Direction f) {
        if (f == Direction.UP) plot(1, 1).show(block, 0, 0, 0, block + "[facing=up]");
        else if (f == Direction.DOWN) plot(2, 1).hold(0, 0, 0).hold(0, 1, 0).hold(0, 2, 0).hold(1, 2, 0).show(block, 1, 1, 0, block + "[facing=down]");
        else plot(3, 3).hold(1, 0, 1).hold(1, 1, 1).show(block, 1 + f.getStepX(), 1, 1 + f.getStepZ(), block + "[facing=" + f + "]");
    }
}
