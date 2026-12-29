package dev.olympus.server;

import com.mojang.serialization.Dynamic;
import dev.olympus.server.SchematicRules.Tier;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Registry-backed analysis of one decoded schematic. Built off the server thread from immutable
 * registry data, block state logic and a recipe snapshot. Never reads or changes a world.
 */
final class SchematicPlan {
    enum Mode { AIR, SKIP, SECONDARY, PLACE, TILL, PATH, POT, BUCKET, WATERLOG }

    /** One distinct palette state. item is the vanilla item path that places it, or null. */
    record Entry(String text, BlockState state, Mode mode, Tier tier, String item, String extra, int units,
                 boolean waterlogged, String reason) {}

    /** A cell to complete. Waterlogging is a second target on the same cell. */
    record Target(int cell, int x, int y, int z, short entry, Mode mode, String item, int units) {}

    record Line(String item, int count, String tier, String source) {}
    record Issue(String block, int count, String tier, String reason) {}
    record Report(String name, String format, int width, int height, int length, int blocks, int targets,
                  int buildable, int supplied, int unsupported, int impossible, int temporary, int entities,
                  int blockEntities, int regions, long effortTicks, String fingerprint, List<Line> materials,
                  List<Issue> skipped, List<String> notes, Drawing drawing, int prefilled) {
        Report withPrefilled(int count) {
            return count == prefilled ? this : new Report(name, format, width, height, length, blocks, targets,
                    buildable, supplied, unsupported, impossible, temporary, entities, blockEntities, regions, effortTicks,
                    fingerprint, materials, skipped, notes, drawing, count);
        }
    }

    // Keep the analyzed shape available after reopening Projects. A compact
    // palette avoids a full block-state string for every cell on each poll.
    record Drawing(List<String> palette, List<Integer> cells) {}
    private static Drawing drawing(SchematicFile.Model model, Entry[] entries, int blocks) {
        if (blocks == 0 || blocks > 8192 || model.width() > 128 || model.length() > 128 || model.height() > 128)
            return null;
        var palette = new LinkedHashMap<String, Integer>();
        var encoded = new ArrayList<Integer>(2 * blocks);
        var cells = model.cells();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] < 0) continue;
            var e = entries[cells[i]];
            if (e.mode() == Mode.AIR) continue;
            if (e.state() == null) return null;
            var text = BlockStateParser.serialize(e.state()).replaceFirst("^minecraft:", "");
            if (text.length() > 192) return null;
            int index = palette.computeIfAbsent(text, ignored -> palette.size());
            if (index >= 512) return null;
            encoded.add(i);
            encoded.add(index);
        }
        return new Drawing(List.copyOf(palette.keySet()), List.copyOf(encoded));
    }

    final String name;
    final SchematicFile.Model model;
    final Entry[] entries;
    final List<Target> targets;
    final int[] order;
    final int[] rank;
    final int[] stage;
    final int[][] deps;
    final boolean[] support;
    final List<SchematicOrder.Temp> temps;
    final Map<String, Integer> bill;
    final Report report;
    final String fingerprint;
    final Map<Integer, SchematicChests.Half> chestPairs;
    final int[] indoorAir;

    int width() { return model.width(); }
    int height() { return model.height(); }
    int length() { return model.length(); }

    static final Set<String> SOURCES = FieldMaterials.sources("oak_log", "spruce_log", "birch_log", "jungle_log", "acacia_log",
            "dark_oak_log", "mangrove_log", "cherry_log", "pale_oak_log", "poplar_log", "cobblestone", "cobbled_deepslate", "sand",
            "red_sand", "dirt", "white_wool", "quartz", "blackstone", "crimson_stem", "crimson_fungus");
    /** CustomSupply heats only these. A furnace recipe for anything else needs a supplied input or output. */
    static final Set<String> SMELTED = FieldMaterials.furnace();
    static final Set<SchematicMaterials.Kind> SKILLS = Set.of(SchematicMaterials.Kind.CRAFT, SchematicMaterials.Kind.SMELT,
            SchematicMaterials.Kind.STONECUT, SchematicMaterials.Kind.WORLD);
    /** Without a stonecutter. Every shape it cuts has a recipe for the bench too. */
    static final Set<SchematicMaterials.Kind> BENCH = Set.of(SchematicMaterials.Kind.CRAFT, SchematicMaterials.Kind.SMELT,
            SchematicMaterials.Kind.WORLD);

    /** The lowest layer lies on the ground, which gets a footing where it is missing. */
    final boolean grounded;
    /** The sections of a large base, or null for an ordinary drawing. */
    final MegabasePlan master;

    private SchematicPlan(String name, SchematicFile.Model model, Entry[] entries, List<Target> targets, int[] order,
                          int[] rank, int[] stage, int[][] deps, boolean[] support, List<SchematicOrder.Temp> temps,
                          Map<String, Integer> bill, Report report, String fingerprint, boolean grounded) {
        this.name = name;
        this.model = model;
        this.entries = entries;
        this.targets = targets;
        this.order = order;
        this.rank = rank;
        this.stage = stage;
        this.deps = deps;
        this.support = support;
        this.temps = temps;
        this.bill = bill;
        this.report = report;
        this.fingerprint = fingerprint;
        this.chestPairs = SchematicChests.pairs(this);
        this.indoorAir = indoorAir();
        this.grounded = grounded;
        var sections = MegabasePlan.of(model);
        this.master = sections == null ? null : sections.outline();
    }

    /** Explicit air over a planned floor with headroom and a higher cover in the
     * same column. Derive it from the drawing so rooms count before roofing.
     * The top of every exposed roof, yard and balcony stays outdoors. */
    private int[] indoorAir() {
        int layer = width() * length();
        var cover = new BitSet(layer);
        var rooms = new it.unimi.dsi.fastutil.ints.IntArrayList();
        var cells = model.cells();
        for (int i = cells.length - 1; i >= 0; i--) {
            if (cells[i] < 0 || entries[cells[i]].mode() != Mode.PLACE) continue;
            int column = i % layer;
            if (cover.get(column) && i + 2 * layer < cells.length
                    && cells[i + layer] >= 0 && entries[cells[i + layer]].mode() == Mode.AIR
                    && cells[i + 2 * layer] >= 0 && entries[cells[i + 2 * layer]].mode() == Mode.AIR)
                rooms.add(i + layer);
            cover.set(column);
        }
        return rooms.toIntArray();
    }

    private volatile SiteDraft draft;

    /** Worked out once, by whoever asks first. Two at the same time get the same. */
    SiteDraft draft() {
        var known = draft;
        if (known == null) draft = known = SiteDraft.of(this);
        return known;
    }

    Entry entry(Target t) { return entries[t.entry()]; }
    BlockState state(Target t) { return entries[t.entry()].state(); }

    /** Pure resolution of a schematic state string with an optional legacy fix and owner substitution. */
    static BlockState parse(String text, int dataVersion, Map<String, String> substitutes) {
        String fixed = text;
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        if (dataVersion > 0 && dataVersion < current) fixed = upgrade(text, dataVersion, current);
        var state = SchematicRules.State.parse(fixed);
        String replacement = substitutes.get(state.id());
        if (replacement != null) fixed = swap(fixed, state, replacement);
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, fixed, false).blockState();
        } catch (Exception unknown) {
            return null;
        }
    }

    /** Keep each property the replacement block also has. Other properties take its defaults. */
    private static String swap(String text, SchematicRules.State from, String to) {
        Block block = BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.Identifier.withDefaultNamespace(to)).orElse(null);
        if (block == null) return text;
        BlockState result = block.defaultBlockState();
        for (var e : from.properties().entrySet()) result = with(result, e.getKey(), e.getValue());
        return BlockStateParser.serialize(result);
    }

    private static BlockState with(BlockState state, String key, String value) {
        var property = state.getBlock().getStateDefinition().getProperty(key);
        return property == null ? state : apply(state, property, value);
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    private static String upgrade(String text, int from, int to) {
        try {
            var parsed = SchematicRules.State.parse(text);
            var tag = new CompoundTag();
            tag.putString("Name", "minecraft:" + parsed.id());
            if (!parsed.properties().isEmpty()) {
                var props = new CompoundTag();
                parsed.properties().forEach(props::putString);
                tag.put("Properties", props);
            }
            var fixed = DataFixers.getDataFixer().update(References.BLOCK_STATE, new Dynamic<>(NbtOps.INSTANCE, tag), from, to)
                    .getValue();
            if (!(fixed instanceof CompoundTag result)) return text;
            String name = result.getStringOr("Name", "");
            var props = result.getCompoundOrEmpty("Properties");
            var values = new HashMap<String, String>();
            for (String key : props.keySet()) values.put(key, props.getStringOr(key, ""));
            return SchematicFile.canonical(name, values);
        } catch (Exception legacy) {
            return text;
        }
    }

    static String path(Block block) { return BuiltInRegistries.BLOCK.getKey(block).getPath(); }

    /** An axe retains the axis of the log or bark block it strips. */
    static BlockState bark(BlockState target, String input) {
        return BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(input))
                .defaultBlockState().setValue(BlockStateProperties.AXIS, target.getValue(BlockStateProperties.AXIS));
    }

    /** Classify one palette state. Pure apart from immutable registry and recipe reads. */
    static Entry classify(String text, BlockState state, java.util.function.Predicate<String> recipes) {
        if (state == null) return new Entry(text, null, Mode.SKIP, Tier.IMPOSSIBLE, null, null, 0, false,
                "not a Java 26.4 block");
        if (state.isAir()) return new Entry(text, state, Mode.AIR, Tier.BUILDABLE, null, null, 0, false, null);
        String id = path(state.getBlock());
        var parsed = SchematicRules.State.parse(BlockStateParser.serialize(state));
        String impossible = SchematicRules.impossible(id);
        if (impossible != null) return new Entry(text, state, Mode.SKIP, Tier.IMPOSSIBLE, null, null, 0, false, impossible);
        String grown = SchematicRules.growthOnly(id);
        if (grown != null) return new Entry(text, state, Mode.SKIP, Tier.UNSUPPORTED, null, null, 0, false, grown);
        String derived = SchematicRules.derived(id);
        if (derived != null) return new Entry(text, state, Mode.SKIP, Tier.BUILDABLE, null, null, 0, false, derived);
        if (secondary(state)) return new Entry(text, state, Mode.SECONDARY, Tier.BUILDABLE, null, null, 0, false, null);
        boolean wet = state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED);
        if (state.getBlock() instanceof LiquidBlock) {
            if (state.getValue(LiquidBlock.LEVEL) != 0)
                return new Entry(text, state, Mode.SKIP, Tier.BUILDABLE, null, null, 0, false, "flowing fluid forms from its source");
            String bucket = state.is(Blocks.WATER) ? "water_bucket" : "lava_bucket";
            return new Entry(text, state, Mode.BUCKET, tier(bucket, recipes), bucket, null, 1, false, null);
        }
        switch (id) {
            case "farmland" -> { return new Entry(text, state, Mode.TILL, Tier.BUILDABLE, "dirt", "wooden_hoe", 1, false, null); }
            case "dirt_path" -> { return new Entry(text, state, Mode.PATH, Tier.BUILDABLE, "dirt", "wooden_shovel", 1, false, null); }
            default -> {}
        }
        if (state.getBlock() instanceof FlowerPotBlock pot && pot.getPotted() != Blocks.AIR) {
            String plant = BuiltInRegistries.ITEM.getKey(pot.getPotted().asItem()).getPath();
            if (pot.getPotted().asItem() == Items.AIR)
                return new Entry(text, state, Mode.SKIP, Tier.UNSUPPORTED, null, null, 0, false, "potted plant has no item");
            Tier worst = worse(tier("flower_pot", recipes), tier(plant, recipes));
            return new Entry(text, state, Mode.POT, worst, "flower_pot", plant, 1, false, null);
        }
        String placed = SchematicRules.placedAs(id);
        Block block = placed.equals(id) ? state.getBlock()
                : BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.Identifier.withDefaultNamespace(placed)).orElse(state.getBlock());
        var item = block.asItem();
        if (item == Items.AIR) return new Entry(text, state, Mode.SKIP, Tier.UNSUPPORTED, null, null, 0, false,
                "no item places this block");
        String itemId = BuiltInRegistries.ITEM.getKey(item).getPath();
        int units = SchematicRules.units(parsed);
        String bark = SchematicRules.unstripped(itemId);
        Tier tier = tier(bark == null ? itemId : bark, recipes);
        if (wet) tier = worse(tier, tier("water_bucket", recipes));
        return new Entry(text, state, Mode.PLACE, tier, itemId, null, units, wet, null);
    }

    /** Why no crew can put a block into exactly this state, or null when ordinary clicks do. A drawing asks before it takes a state. */
    static String unplaceable(BlockState state) {
        var entry = classify("", state, item -> true);
        return entry.mode() == Mode.SKIP ? entry.reason()
                : SchematicRules.unreachable(SchematicRules.State.parse(BlockStateParser.serialize(state)));
    }

    static boolean secondary(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF))
            return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
        return state.getBlock() instanceof AbstractBedBlock && state.getValue(AbstractBedBlock.PART) == BedPart.HEAD;
    }

    /** The other cell a primary half occupies, or null. */
    static BlockPos partner(BlockState state, BlockPos pos) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return pos.above();
        if (state.getBlock() instanceof AbstractBedBlock) return pos.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING));
        return null;
    }

    private static Tier worse(Tier a, Tier b) { return a.ordinal() >= b.ordinal() ? a : b; }

    static Tier tier(String item, java.util.function.Predicate<String> own) {
        return own.test(item) ? Tier.BUILDABLE : Tier.SUPPLIED;
    }

    /** Only the furnace outputs our crew can actually produce enter the planner. */
    static List<SchematicMaterials.Recipe> executable(List<SchematicMaterials.Recipe> recipes) {
        return recipes.stream().filter(r -> r.kind() != SchematicMaterials.Kind.SMELT || SMELTED.contains(r.output())).toList();
    }

    /** What stands beside or inside the drawing without being part of it, such as the next section of a base. Null for nothing. */
    interface Beside {
        Beside NOTHING = (x, y, z) -> null;
        BlockState at(int x, int y, int z);
        /** Right below the drawing is the ground. Not so below a bridge. */
        default boolean ground() { return true; }
    }

    /** Read-only view of the plan as if every target were present, for vanilla survival checks. */
    record Snapshot(BlockState[] grid, short[] cells, int w, int h, int l, Beside beside) {
        BlockState get(BlockPos pos, BlockPos removed) {
            if (pos.equals(removed)) return Blocks.AIR.defaultBlockState();
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            if (y < 0 && beside.ground()) return Blocks.GRASS_BLOCK.defaultBlockState();
            var s = part(x, y, z) ? grid[(y * l + z) * w + x] : foreign(x, y, z);
            return s == null ? Blocks.AIR.defaultBlockState() : s;
        }

        /** The drawing says something about this cell. */
        private boolean part(int x, int y, int z) {
            return x >= 0 && x < w && z >= 0 && z < l && y >= 0 && y < h && cells[(y * l + z) * w + x] >= 0;
        }

        /** A cell of the lowest layer that the drawing leaves alone keeps the ground that is there. */
        BlockState foreign(int x, int y, int z) {
            var other = beside.at(x, y, z);
            if (other != null) return other;
            return beside.ground() && y == 0 && x >= 0 && x < w && z >= 0 && z < l ? Blocks.GRASS_BLOCK.defaultBlockState() : null;
        }

        /** A block that is there already holds this one on a side of use to it, so it needs no neighbor from the drawing first. */
        boolean leans(int x, int y, int z, java.util.Collection<Direction> sides) {
            if (y == 0 && beside.ground() && sides.contains(Direction.DOWN)) return true;
            for (var d : sides) {
                int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
                if (part(nx, ny, nz)) continue;
                var other = foreign(nx, ny, nz);
                if (other != null && !other.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return true;
            }
            return false;
        }

        LevelReader reader(BlockPos[] removed) {
            return (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                    (self, method, args) -> switch (method.getName()) {
                        case "getBlockState" -> get((BlockPos) args[0], removed[0]);
                        case "getFluidState" -> get((BlockPos) args[0], removed[0]).getFluidState();
                        case "isEmptyBlock" -> get((BlockPos) args[0], removed[0]).isAir();
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> self == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }

    /**
     * Whether a block waits for the one below it. Not when the plan lays the lower one later: an upside-down stair or a beam
     * under a ceiling hangs from the block above, and each of the two would wait for the other. The last log of a row under the
     * edge of a roof is no such beam: it hangs on the log beside it, and once the board is on it hardly anybody gets at its end.
     * At twelve of fourteen such corners of seven lodges of the 26th that board came first, up to 8,200 ticks before the log.
     */
    boolean waitsFor(int upper, int lower) {
        return stage[lower] < SchematicOrder.CLOSING && (rank[lower] < rank[upper] || onlyEnds(lower)) && Arrays.stream(deps[lower]).noneMatch(d -> d == upper);
    }

    /** Whether a lying log keeps nothing but its ends in the finished house, apart from its upper side. Reads three cells. */
    boolean onlyEnds(int t) {
        var target = targets.get(t);
        var want = state(target);
        if (target.mode() != Mode.PLACE || !want.hasProperty(BlockStateProperties.AXIS) || want.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y) return false;
        for (var side : Direction.values()) {
            if (side == Direction.UP || side.getAxis() == want.getValue(BlockStateProperties.AXIS)) continue;
            int x = target.x() + side.getStepX(), y = target.y() + side.getStepY(), z = target.z() + side.getStepZ();
            if (x < 0 || y < 0 || z < 0 || x >= width() || z >= length()) return false;
            int entry = model.cells()[(y * length() + z) * width() + x];
            var beside = entry < 0 ? null : entries[entry].state();
            if (beside == null || !beside.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, side.getOpposite())) return false;
        }
        return true;
    }

    /** A slab clicked onto the open face of a like one joins it instead of going into the next cell. */
    private static List<Direction> apart(BlockState state, List<Direction> sides, Snapshot plan, Target at) {
        if (!(state.getBlock() instanceof SlabBlock)) return sides;
        return sides.stream().filter(side -> {
            if (side.getAxis() != Direction.Axis.Y) return true;
            var beside = plan.get(new BlockPos(at.x(), at.y() + side.getStepY(), at.z()), null);
            return beside.getBlock() != state.getBlock() || beside.getValue(SlabBlock.TYPE) == SlabType.DOUBLE
                    || beside.getValue(SlabBlock.TYPE) == (side == Direction.DOWN ? SlabType.TOP : SlabType.BOTTOM);
        }).toList();
    }

    /** Whether a body gets through this block of the finished house. A door opens, and a carpet lies on the floor. */
    private static boolean walks(BlockState state) {
        var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return state.getFluidState().isEmpty() && (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock || shape.isEmpty() || shape.max(Direction.Axis.Y) < 0.1);
    }

    /** A slab or stair with whole blocks on five sides or all six goes in together with them. Afterwards nobody can click there. */
    private static boolean boxed(LevelReader plan, BlockPos pos) {
        int open = 0;
        for (var side : Direction.values()) if (!plan.getBlockState(pos.relative(side)).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) open++;
        return open <= 1;
    }

    /** Which halves of its sides this block has, for upper and lower slabs next to it. */
    private static int grip(BlockState state) {
        var shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return shape.isEmpty() ? 0 : (shape.min(Direction.Axis.Y) < 0.4 ? SchematicOrder.LOW : 0) | (shape.max(Direction.Axis.Y) > 0.6 ? SchematicOrder.HIGH : 0);
    }

    private static final LevelReader NOWHERE = new Snapshot(new BlockState[0], new short[0], 0, 0, 0, new Beside() {
        @Override public BlockState at(int x, int y, int z) { return null; }
        @Override public boolean ground() { return false; }
    }).reader(new BlockPos[1]);

    /** Whether the block stays where it is with nothing round it, so that the support it was clicked on can go again. */
    static boolean standsAlone(BlockState state) { return !(state.getBlock() instanceof FallingBlock) && survives(state, NOWHERE, BlockPos.ZERO); }

    private static boolean survives(BlockState state, LevelReader reader, BlockPos pos) {
        try {
            return state.canSurvive(reader, pos);
        } catch (RuntimeException needsLight) {
            // Light, biome or entity rules cannot be checked from a plan. Require the floor instead.
            var below = reader.getBlockState(pos.below());
            return !below.isAir() && below.getFluidState().isEmpty();
        }
    }

    static SchematicPlan analyze(String name, SchematicFile.Model drawn, List<SchematicMaterials.Recipe> allRecipes,
                                 Map<String, String> substitutes) {
        return analyze(name, drawn, allRecipes, substitutes, Beside.NOTHING);
    }

    /** The drawing with the ground as it will be once everything stands. */
    static SchematicGround.Settled settled(SchematicFile.Model drawn, Entry[] entries, Beside beside, java.util.function.Predicate<String> own) {
        var grid = new BlockState[drawn.cells().length];
        for (int i = 0; i < grid.length; i++) if (drawn.cells()[i] >= 0) grid[i] = entries[drawn.cells()[i]].state();
        return SchematicGround.settle(drawn, entries, new Snapshot(grid, drawn.cells(), drawn.width(), drawn.height(), drawn.length(), beside)
                .reader(new BlockPos[1]), own);
    }

    static SchematicPlan analyze(String name, SchematicFile.Model drawn, List<SchematicMaterials.Recipe> allRecipes,
                                 Map<String, String> substitutes, Beside beside) {
        var recipes = executable(allRecipes);
        int w = drawn.width(), h = drawn.height(), l = drawn.length();
        var states = new ArrayList<BlockState>();
        for (var text : drawn.palette()) states.add(parse(text, drawn.dataVersion(), substitutes));
        var hung = DoorSwing.fit(drawn, states::get);
        var palette = hung.palette();
        var parsed = new Entry[palette.size()];
        var own = SchematicMaterials.sourcing(recipes, SOURCES, SKILLS);
        for (int i = 0; i < parsed.length; i++) {
            if (i >= states.size()) states.add(parse(palette.get(i), drawn.dataVersion(), substitutes));
            parsed[i] = classify(palette.get(i), states.get(i), own);
        }
        var settled = settled(hung, parsed, beside, own);
        var model = settled.model();
        var entries = settled.entries();
        short[] cells = model.cells();
        var grid = new BlockState[cells.length];
        int blocks = 0;
        var skipped = new TreeMap<String, int[]>();
        var skipReason = new HashMap<String, Entry>();
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] < 0) continue;
            var e = entries[cells[i]];
            if (e.mode() == Mode.AIR) continue;
            blocks++;
            if (e.mode() == Mode.SKIP) {
                String key = e.state() == null ? e.text() : path(e.state().getBlock());
                skipped.computeIfAbsent(key, k -> new int[1])[0]++;
                skipReason.putIfAbsent(key, e);
                // Derived cells such as piston heads still describe the finished shape for support checks.
                if (e.tier() == Tier.BUILDABLE) grid[i] = e.state();
                continue;
            }
            grid[i] = e.state();
        }
        var snapshot = new Snapshot(grid, cells, w, h, l, beside);
        var removed = new BlockPos[1];
        var reader = snapshot.reader(removed);
        var targets = new ArrayList<Target>();
        int[] targetAt = new int[cells.length];
        java.util.Arrays.fill(targetAt, -1);
        int unsupportedInSource = 0, gravityOverAir = 0;
        var orderTargets = new ArrayList<SchematicOrder.Target>();
        var depLists = new ArrayList<int[]>();
        var stages = new ArrayList<Integer>();
        var supports = new ArrayList<Boolean>();
        int plane = w * l;
        // First pass: create primary targets in index order so dependency indices are stable.
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] < 0) continue;
            var e = entries[cells[i]];
            if (e.mode() == Mode.AIR || e.mode() == Mode.SKIP || e.mode() == Mode.SECONDARY) continue;
            int x = i % w, z = i / w % l, y = i / plane;
            targetAt[i] = targets.size();
            targets.add(new Target(i, x, y, z, cells[i], e.mode(), e.item(), e.units()));
        }
        int primaries = targets.size();
        // Vertical chains over a chandelier need a vertical click face. Start at a solid ceiling
        // and work down. Free-standing chains without a ceiling can still be built from below.
        var suspended = new BitSet(primaries);
        for (int t = primaries - 1; t >= 0; t--) {
            var target = targets.get(t);
            var state = entries[target.entry()].state();
            if (!target.item().endsWith("_chain") || !state.hasProperty(BlockStateProperties.AXIS)
                    || state.getValue(BlockStateProperties.AXIS) != Direction.Axis.Y || target.y() + 1 >= h) continue;
            int above = targetAt[target.cell() + plane];
            if (above < 0) continue;
            var support = entries[targets.get(above).entry()].state();
            if (suspended.get(above) || !(support.getBlock() instanceof FallingBlock)
                    && support.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) suspended.set(t);
        }
        var temps = new ArrayList<SchematicOrder.Temp>();
        var held = new BitSet(primaries);
        var room = new StripRoom(w, l, new StripRoom.View() {
            @Override public boolean stands(int x, int z) { return walks(reader.getBlockState(new BlockPos(x, 1, z))) && walks(reader.getBlockState(new BlockPos(x, 2, z))); }
            @Override public boolean waits(int x, int z) {
                return !reader.getBlockState(new BlockPos(x, 1, z)).isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) && walks(reader.getBlockState(new BlockPos(x, 2, z)));
            }
        });
        for (int t = 0; t < primaries; t++) {
            var target = targets.get(t);
            var e = entries[target.entry()];
            var state = e.state();
            var helpful = apart(state, ClickSpots.sides(state), snapshot, target);
            if (snapshot.leans(target.x(), target.y(), target.z(), helpful)) held.set(t);
            var pos = new BlockPos(target.x(), target.y(), target.z());
            var deps = new ArrayList<Integer>();
            removed[0] = null;
            boolean base = e.mode() == Mode.BUCKET || survives(state, reader, pos);
            if (!base) unsupportedInSource++;
            else if (e.mode() != Mode.BUCKET) for (var d : Direction.values()) {
                var n = pos.relative(d);
                if (n.getY() < 0 || n.getX() < 0 || n.getZ() < 0 || n.getX() >= w || n.getY() >= h || n.getZ() >= l) continue;
                int ni = (n.getY() * l + n.getZ()) * w + n.getX();
                int nt = targetAt[ni];
                // An upper half belongs to its primary, so it is never a separate support.
                if (nt < 0) continue;
                removed[0] = n;
                if (!survives(state, reader, pos)) deps.add(nt);
                removed[0] = null;
            }
            // What the game itself asks for also gives the click. The waits below do not.
            boolean attached = !deps.isEmpty() || e.mode() == Mode.BUCKET;
            if (suspended.get(t)) {
                int above = targetAt[target.cell() + plane];
                if (!deps.contains(above)) deps.add(above);
            }
            boolean falling = state.getBlock() instanceof FallingBlock;
            if (falling && target.y() > 0) {
                int below = targetAt[((target.y() - 1) * l + target.z()) * w + target.x()];
                if (below >= 0) { if (!deps.contains(below)) deps.add(below); }
                else if (reader.getBlockState(pos.below()).isAir()) gravityOverAir++;
            }
            // A pair is placed whole from its primary half. The partner cell only has to be clear.
            var partner = partner(state, pos);
            // Placing bark and then stripping it needs a clear second click. A wall or piece of
            // furniture right beside the floor can close the last stance in a compact room.
            // A block of a wall does not wait where the finished house keeps a place to stand there.
            if (target.y() == 1) {
                boolean wall = state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                for (int x = Math.max(0, target.x() - 1); x <= Math.min(w - 1, target.x() + 1); x++)
                    for (int z = Math.max(0, target.z() - 1); z <= Math.min(l - 1, target.z() + 1); z++) {
                        int floor = targetAt[z * w + x];
                        if (floor >= 0 && SchematicRules.unstripped(targets.get(floor).item()) != null && !deps.contains(floor)
                                && !(wall && (x != target.x() || z != target.z()) && room.open(x, z))) deps.add(floor);
                    }
            }
            // Vanilla can place a floating bed. In a furnished room that can seal the unfinished
            // floor under its head before a worker has a chance to strip the wood with an axe.
            if (state.getBlock() instanceof AbstractBedBlock && partner != null && target.y() > 0) {
                for (var cell : List.of(pos, partner)) {
                    if (cell.getX() < 0 || cell.getX() >= w || cell.getZ() < 0 || cell.getZ() >= l) continue;
                    int below = targetAt[((cell.getY() - 1) * l + cell.getZ()) * w + cell.getX()];
                    if (below >= 0 && !deps.contains(below)) deps.add(below);
                }
            }
            int stage;
            var shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            boolean full = state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (e.mode() == Mode.BUCKET) stage = SchematicOrder.FLUID;
            else if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                    || state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) stage = SchematicOrder.CLOSING;
            else if (partner != null) stage = SchematicOrder.PAIRED;
            // Once something lies on top of gravel nobody gets at its cell any more, so it goes in with the rest of the floor.
            else if (falling && !full) stage = SchematicOrder.GRAVITY;
            else if ((attached || suspended.get(t)) && !full) stage = deps.stream().anyMatch(d -> entries[targets.get(d).entry()].mode() == Mode.BUCKET)
                    ? SchematicOrder.ON_FLUID : SchematicOrder.ATTACHED;
            else if (full) stage = target.y() == 0 ? SchematicOrder.FOUNDATION : SchematicOrder.SOLID;
            else stage = shape.isEmpty() ? SchematicOrder.ATTACHED : boxed(reader, pos) ? SchematicOrder.SOLID : SchematicOrder.SHAPED;
            boolean clickable = e.mode() != Mode.BUCKET && !state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
            int[] depArray = deps.stream().mapToInt(Integer::intValue).toArray();
            depLists.add(depArray);
            stages.add(stage);
            supports.add(clickable);
            int sides = 0;
            for (var d : helpful) sides |= SchematicOrder.side(d.getStepX(), d.getStepY(), d.getStepZ());
            orderTargets.add(new SchematicOrder.Target(target.x(), target.y(), target.z(), stage, depArray, clickable,
                    attached, sides, grip(state)));
        }
        // Waterlogging targets follow their block and the fluid stage.
        for (int t = 0; t < primaries; t++) {
            var target = targets.get(t);
            var e = entries[target.entry()];
            if (!e.waterlogged()) continue;
            targets.add(new Target(target.cell(), target.x(), target.y(), target.z(), target.entry(), Mode.WATERLOG,
                    "water_bucket", 1));
            int[] dep = {t};
            depLists.add(dep);
            stages.add(SchematicOrder.FLUID);
            supports.add(false);
            orderTargets.add(new SchematicOrder.Target(target.x(), target.y(), target.z(), SchematicOrder.FLUID, dep, false, true));
        }
        var free = new BitSet(cells.length);
        var standing = targetAt.clone();
        for (int i = 0; i < cells.length; i++) if (targetAt[i] < 0 && (cells[i] < 0 || grid[i] == null)) {
            var other = cells[i] >= 0 ? null : snapshot.foreign(i % w, i / (w * l), i / w % l);
            if (other == null || other.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) free.set(i);
            else standing[i] = SchematicOrder.STANDS;
        }
        var result = SchematicOrder.order(orderTargets, w, h, l, standing, free, held, beside.ground());
        temps.addAll(result.temps());
        // Bill of materials and feasibility.
        var bill = new TreeMap<String, Integer>();
        int buildable = 0, supplied = 0;
        for (var target : targets) {
            var e = entries[target.entry()];
            // A water bucket comes from a supplied or stored bucket. The crew does not mine iron for one yet.
            if (target.mode() == Mode.WATERLOG) { bill.merge("water_bucket", 1, Integer::sum); supplied++; continue; }
            bill.merge(target.item(), target.units(), Integer::sum);
            if (target.mode() == Mode.POT) bill.merge(e.extra(), 1, Integer::sum);
            if (e.tier() == Tier.BUILDABLE) buildable++;
            else supplied++;
        }
        int impossible = 0, unsupported = 0;
        var issues = new ArrayList<Issue>();
        for (var s : skipped.entrySet()) {
            var e = skipReason.get(s.getKey());
            int n = s.getValue()[0];
            if (e.tier() == Tier.IMPOSSIBLE) impossible += n;
            else if (e.tier() == Tier.UNSUPPORTED) unsupported += n;
            issues.add(new Issue(s.getKey(), n, e.tier().name().toLowerCase(java.util.Locale.ROOT), e.reason()));
        }
        issues.sort(Comparator.comparingInt(Issue::count).reversed());
        // Price the raw log/wood recipe while keeping the paid and displayed bill exact.
        var inputs = new TreeMap<String, Integer>();
        for (var b : bill.entrySet()) {
            String bark = SchematicRules.unstripped(b.getKey());
            inputs.merge(b.getKey().equals("grass_block") ? "dirt" : bark == null ? b.getKey() : bark, b.getValue(), Integer::sum);
        }
        var planned = SchematicMaterials.plan(inputs, Map.of(), recipes, SOURCES, SKILLS);
        var lines = new ArrayList<Line>();
        for (var b : bill.entrySet()) {
            String bark = SchematicRules.unstripped(b.getKey());
            boolean mine = planned.acquirable().contains(b.getKey().equals("grass_block") ? "dirt" : bark == null ? b.getKey() : bark);
            String source = !mine ? "supply" : b.getKey().equals("grass_block") ? "grow on dirt" : bark != null ? "strip with axe" : SOURCES.contains(b.getKey()) ? "gather"
                    : SMELTED.contains(b.getKey()) ? "smelt" : "craft";
            lines.add(new Line(b.getKey(), b.getValue(), mine ? "buildable" : "supplied", source));
        }
        lines.sort(Comparator.comparing((Line line) -> line.tier().equals("buildable")).thenComparing(Line::count,
                Comparator.reverseOrder()));
        var notes = new ArrayList<String>();
        if (model.entities() > 0) notes.add(model.entities() + " entities ignored");
        if (model.blockEntities() > 0) notes.add(model.blockEntities() + " block entity records ignored: containers are placed empty and signs blank");
        if (unsupportedInSource > 0) notes.add(unsupportedInSource + " blocks lack vanilla support in the file and may fail");
        if (gravityOverAir > 0) notes.add(gravityOverAir + " gravity blocks rest on air and need a supplied support");
        if (!temps.isEmpty()) notes.add(temps.size() + " temporary supports will be placed and removed");
        if (result.unsupported().cardinality() > 0)
            notes.add(result.unsupported().cardinality() + " blocks have no buildable support path");
        if (settled.changed() > 0) notes.add(settled.changed() + " cells of covered ground are built as dirt or netherrack, which they would turn into");
        if (bill.containsKey("grass_block")) notes.add("Grass grows on dirt from nearby grass. Only isolated spots need a grass block or Silk Touch.");
        if (bill.keySet().stream().anyMatch(id -> SchematicRules.unstripped(id) != null))
            notes.add("Workers can strip matching logs and wood in place with an axe.");
        if (hung != drawn) notes.add("Some doors swing the other way: the game hangs a door on the wall beside it");
        if (model.regions() > 1) notes.add(model.regions() + " Litematica regions merged");
        long effort = planned.effortTicks() + (long) temps.size() * 2 * SchematicMaterials.PLACE_TICKS;
        // Of the file as it was, or a site begun before a door was turned would not be known again.
        var fingerprint = fingerprint(drawn, Arrays.copyOf(parsed, drawn.palette().size()));
        var report = new Report(name, model.format(), w, h, l, blocks, targets.size(), buildable, supplied, unsupported,
                impossible, temps.size(), model.entities(), model.blockEntities(), model.regions(), effort, fingerprint,
                List.copyOf(lines.subList(0, Math.min(512, lines.size()))),
                List.copyOf(issues.subList(0, Math.min(512, issues.size()))), List.copyOf(notes), drawing(model, entries, blocks), 0);
        int[] stageArray = stages.stream().mapToInt(Integer::intValue).toArray();
        boolean[] supportArray = new boolean[supports.size()];
        for (int i = 0; i < supportArray.length; i++) supportArray[i] = supports.get(i);
        return new SchematicPlan(name, model, entries, List.copyOf(targets), result.order(), result.rank(), stageArray,
                depLists.toArray(int[][]::new), supportArray, List.copyOf(temps), Map.copyOf(bill), report, fingerprint, beside.ground());
    }

    /** Stable identity of the decoded content, independent of file name and compression. */
    static String fingerprint(SchematicFile.Model model, Entry[] entries) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(ByteBuffer.allocate(12).putInt(model.width()).putInt(model.height()).putInt(model.length()).array());
            // A master plan is part of what the owner approves. Ordinary drawings keep the identity they always had.
            if (model.sections() != null) digest.update((model.ground() + model.sections()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for (var e : entries) digest.update((e.state() == null ? e.text() : BlockStateParser.serialize(e.state()))
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var buffer = ByteBuffer.allocate(1 << 15);
            for (short c : model.cells()) {
                if (!buffer.hasRemaining()) {
                    digest.update(buffer.flip());
                    buffer.clear();
                }
                buffer.putShort(c);
            }
            digest.update(buffer.flip());
            return HexFormat.of().formatHex(digest.digest(), 0, 8);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** The review shown before the owner authorizes a build. Block lists stay on the server. */
    LiveSnapshot.Project preview() {
        var top = new LinkedHashMap<String, Integer>();
        for (var e : sorted(bill).entrySet()) {
            if (top.size() >= 48) break;
            top.put(e.getKey(), e.getValue());
        }
        return new LiveSnapshot.Project(StudioDesigns.title(name), "preview ready", List.of(), 0, targets.size(), null, null, null, top,
                List.of(), List.of(), false, null, null, null, null, null, null, null, null, report);
    }

    /** Ordered materials still due, for status lines. */
    static Map<String, Integer> sorted(Map<String, Integer> remaining) {
        var out = new LinkedHashMap<String, Integer>();
        remaining.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }
}
