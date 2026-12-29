package dev.olympus.server;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * What vanilla places for a click, without a server. A body stands on any footing around one cell, looks at any point of the
 * blocks beside it and clicks. The answers come from the game's own item and block code on a level that only holds a few blocks.
 */
final class ClickBench {
    /** The cell to fill. Everything the bench looks at lies within a few blocks of it. */
    static final BlockPos CELL = new BlockPos(0, 64, 0);
    /** The reach the shipped solver allows itself. That class cannot load without a server. */
    private static final double REACH = 4.4;

    /** One click that vanilla would answer with this state. look is the horizontal way the body faces. */
    record Shot(Direction side, BlockPos feet, Vec3 eye, Direction look, boolean sneak, BlockState state) {}

    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    final Level level;
    private final Body body;
    private static Method placement, allowed;
    private static Field position;

    ClickBench() {
        start();
        level = bare(Level.class);
        level.blocks = blocks;
        level.border = new WorldBorder();
        level.random = RandomSource.create(1);
        body = bare(Body.class);
        body.level = level;
    }

    private static boolean started;

    /** Registry and block tags as a server has them. */
    @SuppressWarnings("deprecation")
    static synchronized void start() {
        if (started) return;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var packs = List.of(ServerPacksSource.createVanillaPackSource().fullResources());
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, packs)) {
            for (var tags : TagLoader.loadTagsForExistingRegistries(resources, registries)) tags.apply();
        }
        try {
            placement = BlockItem.class.getDeclaredMethod("getPlacementState", BlockPlaceContext.class);
            allowed = BlockItem.class.getDeclaredMethod("canPlace", BlockPlaceContext.class, BlockState.class);
            position = Entity.class.getDeclaredField("position");
            position.setAccessible(true);
            placement.setAccessible(true);
            allowed.setAccessible(true);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
        // A stack asks its item for components. None of them matters for a placement.
        for (var item : BuiltInRegistries.ITEM) item.builtInRegistryHolder().bindComponents(DataComponentMap.EMPTY);
        started = true;
    }

    void clear() { blocks.clear(); }
    void set(BlockPos at, BlockState state) { blocks.put(at.immutable(), state); }
    BlockState get(BlockPos at) { return level.getBlockState(at); }

    static BlockState state(String text) {
        start();
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException error) {
            throw new AssertionError(text, error);
        }
    }

    /** The state this click would leave in the cell, or null when the game refuses it. */
    BlockState predict(ItemStack stack, BlockHitResult hit, BlockPos target) {
        if (!(stack.getItem() instanceof BlockItem item)) return null;
        try {
            var context = item.updatePlacementContext(new Click(level, body, stack, hit));
            if (context == null || !context.canPlace() || !context.getClickedPos().equals(target)) return null;
            var state = (BlockState) placement.invoke(item, context);
            return state != null && (boolean) allowed.invoke(item, context, state) ? state : null;
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), error);
        }
    }

    /** Every click from every footing around the cell until the caller has seen enough, which it says with true.
     * At most 7 x 5 x 5 footings, six sides, nine points, two postures. */
    void shots(ItemStack stack, BlockPos target, Predicate<Shot> enough) { shots(stack, target, null, enough); }

    /** @param want aims at the rows for this state only, as the solver does, or everywhere when it is null */
    void shots(ItemStack stack, BlockPos target, BlockState want, Predicate<Shot> enough) { shots(stack, target, want, 2, enough); }

    /** @param wide how many blocks beside the cell somebody may stand */
    void shots(ItemStack stack, BlockPos target, BlockState want, int wide, Predicate<Shot> enough) {
        for (int y = 2; y >= -4; y--) for (int x = -wide; x <= wide; x++) for (int z = -wide; z <= wide; z++) {
            if (x == 0 && z == 0 && y <= 0 && y >= -1) continue;
            var feet = target.offset(x, y, z);
            var eye = Vec3.atBottomCenterOf(feet).add(0, 1.62, 0);
            if (!get(feet).isAir() || !get(feet.above()).isAir()) continue;
            stand(Vec3.atBottomCenterOf(feet));
            // A second candle or slab goes onto the block that is there already.
            boolean self = !get(target).isAir();
            for (var d : self || want == null || !ClickSpots.turned(want) ? List.of(Direction.values()) : ClickSpots.sides(want)) {
                var support = self ? target : target.relative(d);
                var face = self ? d : d.getOpposite();
                if (get(support).isAir()) continue;
                var outline = ClickSpots.outline(level, support, get(support));
                for (double u : ClickSpots.GRID) for (double v : want == null || self ? ClickSpots.GRID : ClickSpots.rows(want, outline, face)) {
                    var point = ClickSpots.spot(outline, support, face, u, v);
                    var hit = ray(eye, point);
                    if (hit == null || !hit.getBlockPos().equals(support) || hit.getDirection() != face) continue;
                    aim(eye, hit.getLocation());
                    for (boolean sneak : new boolean[]{false, true}) {
                        body.sneak = sneak;
                        var state = predict(stack, hit, target);
                        if (state != null && enough.test(new Shot(d, feet, eye, Direction.fromYRot(body.yaw), sneak, state))) return;
                    }
                }
            }
        }
    }

    /** A single grounded shot, including when the soles are partway up a cell. */
    Shot shot(ItemStack stack, BlockPos target, Vec3 eye, Direction side, double u, double v) {
        var support = target.relative(side);
        var face = side.getOpposite();
        var point = ClickSpots.spot(ClickSpots.outline(level, support, get(support)), support, face, u, v);
        var hit = ray(eye, point);
        if (hit == null || !hit.getBlockPos().equals(support) || hit.getDirection() != face) return null;
        var feet = eye.subtract(0, 1.62, 0);
        stand(feet);
        aim(eye, hit.getLocation());
        body.sneak = false;
        var state = predict(stack, hit, target);
        return state == null ? null : new Shot(side, BlockPos.containing(feet), eye, Direction.fromYRot(body.yaw), false, state);
    }

    private BlockHitResult ray(Vec3 eye, Vec3 point) {
        var dir = point.subtract(eye);
        if (dir.length() > REACH) return null;
        var end = eye.add(dir.normalize().scale(dir.length() + 0.6));
        var hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.BLOCK && !hit.isInside() ? hit : null;
    }

    private void stand(Vec3 feet) {
        try {
            position.set(body, feet);
        } catch (IllegalAccessException error) {
            throw new AssertionError(error);
        }
    }

    private void aim(Vec3 eye, Vec3 point) {
        var d = point.subtract(eye);
        body.yaw = (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0);
        body.pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
    }

    @SuppressWarnings("unchecked")
    private static <T> T bare(Class<T> type) {
        try {
            // By name, since the compiler warns about this class and warnings are errors here.
            var tool = Class.forName("sun.misc.Unsafe");
            var field = tool.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (T) tool.getMethod("allocateInstance", Class.class).invoke(field.get(null), type);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static final class Click extends BlockPlaceContext {
        Click(ServerLevel level, ServerPlayer body, ItemStack stack, BlockHitResult hit) {
            super(level, body, InteractionHand.MAIN_HAND, stack, hit);
        }
    }

    /** Never constructed: a level without chunks, light or time. */
    private static final class Level extends ServerLevel {
        private Map<BlockPos, BlockState> blocks;
        private WorldBorder border;
        private RandomSource random;
        private Level() { super(null, null, null, null, null, null, null, false); }
        @Override public BlockState getBlockState(BlockPos at) { return blocks.getOrDefault(at, Blocks.AIR.defaultBlockState()); }
        @Override public FluidState getFluidState(BlockPos at) { return getBlockState(at).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos at) { return null; }
        @Override public boolean isUnobstructed(BlockState state, BlockPos at, CollisionContext context) { return true; }
        @Override public WorldBorder getWorldBorder() { return border; }
        @Override public RandomSource getRandom() { return random; }
        @Override public long getGameTime() { return 0; }
        @Override public int getMinY() { return -64; }
        @Override public int getMaxY() { return 319; }
        @Override public int getHeight() { return 384; }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.VANILLA_SET; }
        @Override public boolean hasNeighborSignal(BlockPos at) { return false; }
        @Override public int getRawBrightness(BlockPos at, int dark) { return 15; }
        @Override public int getMaxLocalRawBrightness(BlockPos at) { return 15; }
        @Override public int getMaxLocalRawBrightness(BlockPos at, int dark) { return 15; }
        @Override public void scheduleTick(BlockPos at, Block block, int delay) {}
        @Override public void scheduleTick(BlockPos at, Fluid fluid, int delay) {}
        @Override public String toString() { return "bench"; }
    }

    private static final class Body extends ServerPlayer {
        private ServerLevel level;
        private float yaw, pitch;
        private boolean sneak;
        private Body() { super(null, null, null, null); }
        @Override public ServerLevel level() { return level; }
        @Override public float getYRot() { return yaw; }
        @Override public float getXRot() { return pitch; }
        @Override public float getViewYRot(float partial) { return yaw; }
        @Override public float getViewXRot(float partial) { return pitch; }
        @Override public boolean isShiftKeyDown() { return sneak; }
        @Override public ItemStack getItemBySlot(EquipmentSlot slot) { return ItemStack.EMPTY; }
        @Override public boolean isDescending() { return sneak; }
        @Override public boolean canUseGameMasterBlocks() { return false; }
        @Override public String toString() { return "body"; }
    }
}
