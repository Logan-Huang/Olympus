package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Sets the scene of the two stalled orders in a disposable flat world, before play begins: ground with bad footing, snow,
 * raw materials to gather, what already stood of both houses, tools for the crew, and the receipts a restart resumes from.
 * {@link TwinSitesProbe} plays it, and the restart scene can use the same staging. Never called once the crew works.
 */
final class TwinStage {
    private TwinStage() {}

    /** Set with these the stage is the same for the same seed. Clients need no update, and nothing should fall or drip yet. */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    /** Corner of the lodge and of the cottage, on the grass of the flat world. */
    static final int FLOOR = -51;
    static final BlockPos LODGE = new BlockPos(0, FLOOR, 0), COTTAGE = LODGE.offset(TwinPlans.COTTAGE_AT);
    /**
     * Where the raw materials are: beyond the ground that the crew keeps clear round its houses. Three ledges of bare
     * rock lie north, west and south of the yards. A worker takes stone within 12 blocks, at the height of the feet, and never
     * travels for it, so the knoll alone, 27 blocks from the lodge, leaves the crew without any.
     */
    static final BlockPos GROVE = new BlockPos(-54, FLOOR, -24), ROCK = new BlockPos(52, FLOOR, -8), BEACH = new BlockPos(-12, FLOOR, 40),
            NORTH_LEDGE = new BlockPos(2, FLOOR, -15), WEST_LEDGE = new BlockPos(-17, FLOOR, -2), SOUTH_LEDGE = new BlockPos(0, FLOOR, 30);
    private static final int TREES_WIDE = 8, TREES_DEEP = 11, TRUNK = 7;

    /** One of the two orders: its drawing, analysed as the server does it, its place, and what stood when play began. */
    record Order(SchematicProbe.Spec spec, SchematicPlan plan, BlockPos origin, Map<BlockPos, String> standing) {
        String name() { return spec.name().substring("Twin-".length()); }
        BlockPos at(SchematicPlan.Target t) { return origin.offset(t.x(), t.y(), t.z()); }
        BlockPos far() { return origin.offset(spec.w() - 1, spec.h() - 1, spec.l() - 1); }
    }

    /** Writes the drawing into this world's blueprint folder and reads it back the way a preview does. */
    static Order order(MinecraftServer server, SchematicProbe.Spec spec, BlockPos origin, Map<BlockPos, String> standing) {
        var file = FabricLoader.getInstance().getConfigDir().resolve("olympus-blueprints").resolve(spec.name() + ".schem");
        try {
            SchematicProbe.write(file, spec);
            var plan = SchematicPlan.analyze(spec.name() + ".schem", SchematicFile.read(file), SchematicRecipes.capture(server), Map.of());
            var r = plan.report;
            check(plan.targets.size() == TwinPlans.targets(spec) && r.skipped().isEmpty() && r.supplied() == 0,
                    "The crew cannot source every block of " + spec.name() + ": " + r.materials() + " " + r.skipped());
            return new Order(spec, plan, origin, standing);
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }

    static Order lodge(MinecraftServer server) { return order(server, TwinPlans.lodge(), LODGE, TwinPlans.lodgeStanding()); }
    static Order cottage(MinecraftServer server) { return order(server, TwinPlans.cottage(), COTTAGE, TwinPlans.cottageStanding()); }

    /** The blocks of an order that stood before the crew came back. */
    static void raise(ServerLevel level, Order order) {
        order.standing.forEach((cell, text) -> set(level, order.origin.offset(cell), state(text)));
        // Once more, now that every neighbour stands: panes, stairs and chests take their shape from them.
        for (var cell : order.standing.keySet()) {
            var at = order.origin.offset(cell);
            level.setBlock(at, Block.updateFromNeighbourShapes(level.getBlockState(at), level, at), QUIET);
        }
    }

    /**
     * Bad footing. Two shafts of two blocks lie under the open corner of the lodge's floor, with a hollow beneath the lip of
     * finished floor beside them. A ditch of two runs along the outside of the wall towards the cottage, half hidden under
     * the turf, and the ground of the yards is one lower in places.
     */
    static void dig(ServerLevel level) {
        for (int[] c : new int[][]{{20, -1, 1}, {20, -2, 1}, {21, -1, 2}, {21, -2, 2}, {21, -1, 1}, {22, -1, 1}, {22, -1, 2},
                {19, -2, 1}, {18, -2, 1}, {19, -2, 2}, {20, -2, 2}, {21, -2, 3}, {21, -2, 4}}) air(level, LODGE.offset(c[0], c[1], c[2]));
        for (int z = 3; z <= 8; z++) {
            air(level, LODGE.offset(27, -1, z));
            air(level, LODGE.offset(27, -2, z));
            air(level, LODGE.offset(26, -2, z));
            if (z >= 6) air(level, LODGE.offset(26, -1, z));
        }
        for (int[] c : new int[][]{{24, 15}, {25, 15}, {25, 16}, {30, 18}, {30, 19}, {31, 19}, {21, 19}, {21, 20}, {22, 21}, {-1, 4}, {-1, 5}, {-2, 5}})
            air(level, LODGE.offset(c[0], -1, c[1]));
    }

    /** Boulders and bushes round both yards, where somebody would like to put a crafting table or a furnace. */
    static void clutter(ServerLevel level, long seed) {
        var random = new Random(seed * 31 + 7);
        for (int i = 0; i < 40; i++) {
            int x = -10 + random.nextInt(50), z = -10 + random.nextInt(44);
            // The path round a house, its own four blocks and everything in it stay free.
            if (x >= -2 && x <= 32 && z >= -2 && z <= 26) continue;
            var at = LODGE.offset(x, 0, z);
            set(level, at, i % 2 == 0 ? Blocks.COBBLESTONE.defaultBlockState()
                    : Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true));
        }
    }

    /** Spruces to fell, rock with coal in it, and a beach. Everything raw, on the surface and in the open. */
    static void supplies(ServerLevel level, boolean near) {
        if (near) {
            ledge(level, NORTH_LEDGE, 21, 9);
            ledge(level, WEST_LEDGE, 10, 16);
            ledge(level, SOUTH_LEDGE, 12, 7);
        }
        for (int i = 0; i < TREES_WIDE; i++) for (int j = 0; j < TREES_DEEP; j++) tree(level, GROVE.offset(i * 5, 0, j * 5 + i % 2 * 2));
        for (int x = 0; x < 13; x++) for (int z = 0; z < 17; z++) for (int y = -1; y < 3; y++) {
            if (y > 0 && (x < y || z < y || x > 12 - y || z > 16 - y)) continue;
            var at = ROCK.offset(x, y, z);
            set(level, at, rock(x, y, z));
        }
        for (int x = 0; x < 28; x++) for (int z = 0; z < 14; z++) {
            set(level, BEACH.offset(x, -1, z), Blocks.SAND.defaultBlockState());
            set(level, BEACH.offset(x, -2, z), Blocks.SAND.defaultBlockState());
            set(level, BEACH.offset(x, -3, z), Blocks.SANDSTONE.defaultBlockState());
        }
    }

    /** Bare rock, one block higher than the grass and two deep. */
    private static void ledge(ServerLevel level, BlockPos corner, int wide, int deep) {
        for (int x = 0; x < wide; x++) for (int z = 0; z < deep; z++) for (int y = -1; y <= 0; y++) set(level, corner.offset(x, y, z), rock(x, y, z));
    }

    private static BlockState rock(int x, int y, int z) {
        return (Math.floorMod(x * 7 + z * 3 + y * 5, 11) == 0 ? Blocks.COAL_ORE : Blocks.STONE).defaultBlockState();
    }

    static void tree(ServerLevel level, BlockPos foot) { tree(level, foot, Blocks.SPRUCE_LOG, Blocks.SPRUCE_LEAVES); }

    static void tree(ServerLevel level, BlockPos foot, net.minecraft.world.level.block.Block log, net.minecraft.world.level.block.Block leaves) {
        for (int y = 0; y < TRUNK; y++) set(level, foot.above(y), log.defaultBlockState());
        for (int y = 3; y <= TRUNK; y++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int off = Math.abs(dx) + Math.abs(dz);
            if (y < TRUNK && off == 0 || off > (y % 2 == 1 && y < TRUNK ? 2 : 1)) continue;
            set(level, foot.offset(dx, y, dz), leaves.defaultBlockState().setValue(BlockStateProperties.DISTANCE, Math.max(1, off)));
        }
    }

    /** Snow of one or two layers on open ground, on the walls and roofs, and on the floor of the lodge, which has no roof yet. */
    static void snow(ServerLevel level, long seed) {
        var random = new Random(seed * 17 + 3);
        for (int x = -10; x <= 40; x++) for (int z = -10; z <= 34; z++) {
            double chance = random.nextDouble();
            if (chance > 0.6) continue;
            var at = LODGE.offset(x, 14, z);
            while (at.getY() > FLOOR - 4 && level.getBlockState(at).isAir()) at = at.below();
            var snow = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, chance < 0.2 ? 2 : 1);
            if (snow.canSurvive(level, at.above())) set(level, at.above(), snow);
        }
    }

    /** All 25 in the yard, on open ground south and west of both houses, the same places for the same seed. */
    static void gather(ServerLevel level, List<EntityPlayerMPFake> crew, long seed) {
        var random = new Random(seed * 13 + 1);
        for (int i = 0; i < crew.size(); i++) {
            var at = LODGE.offset(-7 + i % 9 * 3 + random.nextInt(2), 0, 19 + i / 9 * 4 + random.nextInt(2));
            while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
            put(crew.get(i), at);
        }
    }

    /** What a crew half way through its game carries: tools and bread. No building material and nothing to climb on. */
    static void tools(EntityPlayerMPFake p) {
        p.getInventory().clearContent();
        for (var id : List.of("iron_sword", "iron_pickaxe", "stone_axe", "stone_shovel")) give(p, id, 1);
        give(p, "bread", 24);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
    }

    /**
     * What a server finds after a restart: this order was under way and these cells were paid. The shipped server then reads
     * the drawing again, calls its crew and goes on, without any help of the test.
     */
    static void receipt(SchematicArchive archive, Order order) {
        var done = new BitSet();
        for (int t = 0; t < order.plan.targets.size(); t++) {
            var target = order.plan.targets.get(t);
            if (order.standing.containsKey(new BlockPos(target.x(), target.y(), target.z()))) done.set(t);
        }
        check(done.cardinality() == order.standing.size(), "Receipt and world differ for " + order.name());
        archive.record(new SchematicArchive.Site(order.plan.fingerprint, order.plan.name, order.origin.getX(), order.origin.getY(),
                order.origin.getZ(), order.spec.w(), order.spec.h(), order.spec.l(), order.plan.targets.size(),
                SchematicArchive.encode(done), List.of(), false, true));
    }

    /** A few zombies and skeletons beside the houses. A helmet each, so that daylight does not settle it. */
    static List<Mob> raid(ServerLevel level, long seed) {
        var random = new Random(seed * 19 + 5);
        var mobs = new ArrayList<Mob>();
        for (int i = 0; i < 6; i++) {
            EntityType<? extends Mob> type = i < 4 ? EntityTypes.ZOMBIE : EntityTypes.SKELETON;
            Mob mob = type.create(level, EntitySpawnReason.EVENT);
            check(mob != null, "No " + type);
            var at = LODGE.offset(34 + random.nextInt(4), 0, 2 + i * 3);
            while (!level.getBlockState(at).getCollisionShape(level, at).isEmpty()) at = at.above();
            mob.snapTo(Vec3.atBottomCenterOf(at), 90, 0);
            mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            if (type == EntityTypes.SKELETON) mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
            mob.setPersistenceRequired();
            check(level.addFreshEntity(mob), "No room for " + type);
            mobs.add(mob);
        }
        return mobs;
    }

    // ---- What stands ----

    /** Cells of the order that stand as drawn, looked up in the world and not in anybody's books. */
    static int standing(ServerLevel level, Order order) { return order.plan.targets.size() - wrong(level, order).size(); }

    /** Offsets of the cells that differ from the drawing, with the block each one should have. */
    static List<String> wrong(ServerLevel level, Order order) {
        var wrong = new ArrayList<String>();
        for (var t : order.plan.targets) {
            var at = order.at(t);
            var want = order.plan.state(t);
            var have = level.getBlockState(at);
            boolean fine = have == want;
            if (!fine && have.is(want.getBlock())) {
                var pair = order.plan.chestPairs.get(t.cell());
                fine = pair != null ? pair.matches(have) : SchematicRules.compare(SchematicRules.State.parse(BlockStateParser.serialize(want)),
                        SchematicRules.State.parse(BlockStateParser.serialize(have))) != SchematicRules.Match.WRONG;
            }
            var partner = SchematicPlan.partner(want, at);
            if (fine && partner != null) fine = level.getBlockState(partner).is(want.getBlock());
            if (!fine) wrong.add(t.x() + "," + t.y() + "," + t.z() + "=" + t.item() + (have.isAir() ? "" : "(" + id(have) + ")"));
        }
        return wrong;
    }

    /** Everything solid in and around both houses before play begins, to tell afterwards what the crew left lying about. */
    static Map<BlockPos, BlockState> survey(ServerLevel level, Order order) {
        var before = new HashMap<BlockPos, BlockState>();
        for (var at : BlockPos.betweenClosed(order.origin.offset(-4, 0, -4), order.far().offset(4, 3, 4))) {
            var state = level.getBlockState(at);
            if (!state.isAir()) before.put(at.immutable(), state);
        }
        return before;
    }

    /** Blocks above the floor that belong to no drawing and were not there before. Snow does not count under the open sky. */
    static List<String> leftovers(ServerLevel level, Order order, Map<BlockPos, BlockState> before, List<Order> all) {
        var found = new ArrayList<String>();
        var rooms = new java.util.HashSet<BlockPos>();
        for (int i : order.plan.indoorAir) rooms.add(order.origin.offset(i % order.spec.w(), i / (order.spec.w() * order.spec.l()),
                i / order.spec.w() % order.spec.l()));
        for (var at : BlockPos.betweenClosed(order.origin.offset(-4, 0, -4), order.far().offset(4, 3, 4))) {
            var state = level.getBlockState(at);
            if (state.isAir() || state.is(Blocks.SNOW) && !rooms.contains(at)) continue;
            if (all.stream().anyMatch(o -> o.spec.blocks().containsKey(at.subtract(o.origin)))) continue;
            var was = before.get(at);
            if (was != null && was.is(state.getBlock())) continue;
            found.add(at.subtract(order.origin).toShortString().replace(" ", "") + "=" + id(state));
        }
        return found;
    }

    /**
     * Raw material on the surface around the houses, counted in the world: logs, sand, coal, and stone that a worker can take,
     * which is at the height of the feet with nothing on top. One look at a box of 131 x 92 x 18, only before play and after it.
     */
    static Map<String, Integer> raw(ServerLevel level, List<Order> orders) {
        var found = new TreeMap<String, Integer>();
        for (var at : BlockPos.betweenClosed(new BlockPos(-60, FLOOR - 3, -30), new BlockPos(70, FLOOR + 14, 61))) {
            var state = level.getBlockState(at);
            if (state.isAir() || orders.stream().anyMatch(o -> o.spec.blocks().containsKey(at.subtract(o.origin)))) continue;
            var id = id(state);
            if (id.equals("stone") && (at.getY() != FLOOR || !level.getBlockState(at.above()).isAir())) continue;
            if (List.of("spruce_log", "sand", "coal_ore", "stone").contains(id)) found.merge(id, 1, Integer::sum);
        }
        return found;
    }

    /**
     * Raw material the scene holds, against what is still due. Says so before play begins if nobody could ever finish.
     * Half as much again must be there, for tools, fuel and furnaces.
     */
    static void solvable(List<Order> orders, Map<String, Integer> raw, boolean near) {
        var due = new TreeMap<String, Integer>();
        for (var order : orders) TwinPlans.bill(order.spec, order.standing).forEach((id, n) -> due.merge(id, n, Integer::sum));
        // Four planks a log. Six planks make four stairs, three make six slabs, six make three doors, eight a chest.
        int planks = due.getOrDefault("spruce_planks", 0) + 6 * Math.ceilDiv(due.getOrDefault("spruce_stairs", 0), 4)
                + 3 * Math.ceilDiv(due.getOrDefault("spruce_slab", 0), 6) + 6 * Math.ceilDiv(due.getOrDefault("spruce_door", 0), 3)
                + 8 * due.getOrDefault("chest", 0);
        int logs = due.getOrDefault("spruce_log", 0) + Math.ceilDiv(planks, 4);
        int sand = due.getOrDefault("glass", 0) + 4 * due.getOrDefault("sandstone", 0);
        int stone = due.getOrDefault("stone_bricks", 0);
        check(logs * 3 / 2 <= raw.getOrDefault("spruce_log", 0) && sand * 3 / 2 <= raw.getOrDefault("sand", 0)
                        && (!near || stone * 3 / 2 <= raw.getOrDefault("stone", 0)),
                "Too little raw material for " + logs + " logs, " + sand + " sand and " + stone + " stone due: " + raw);
    }

    // ---- Small things ----

    static BlockState state(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException bad) {
            throw new AssertionError("Bad fixture block " + text, bad);
        }
    }

    static Item item(String id) { return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)); }
    static String id(BlockState state) { return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(); }

    static void give(ServerPlayer p, String id, int count) {
        for (int left = count; left > 0; ) {
            var stack = new ItemStack(item(id));
            stack.setCount(Math.min(left, stack.getMaxStackSize()));
            left -= stack.getCount();
            check(p.getInventory().add(stack) && stack.isEmpty(), "Cannot carry " + id);
        }
    }

    static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.snapTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void set(ServerLevel level, BlockPos at, BlockState state) { level.setBlock(at, state, QUIET); }
    private static void air(ServerLevel level, BlockPos at) { set(level, at, Blocks.AIR.defaultBlockState()); }

    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
