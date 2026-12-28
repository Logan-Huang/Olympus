package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.function.Predicate;

/** Inspect the first visible surface only. Never cause a chunk load while looking. */
final class Sight {
    static final int RANGE = 20;
    static final int VIEW = 6 * 16;

    private Sight() {}

    static BlockHitResult ray(ServerPlayer player, Vec3 to) {
        return ray(player, to, VIEW);
    }

    static BlockHitResult ray(ServerPlayer player, Vec3 to, int range) {
        return ray(player, to, range, ClipContext.Fluid.NONE);
    }

    static BlockHitResult ray(ServerPlayer player, Vec3 to, int range, ClipContext.Fluid fluids) {
        return ray(player, to, range, fluids, ClipContext.Block.OUTLINE);
    }

    /** What would stop a swimmer. Weed and reeds do not. */
    static BlockHitResult solid(ServerPlayer player, Vec3 to, int range) {
        return ray(player, to, range, ClipContext.Fluid.NONE, ClipContext.Block.COLLIDER);
    }

    /** A thrown item passes through short grass. Solid shapes still block the low toss. */
    static boolean clearToss(ServerPlayer player, Vec3 to) {
        var hit = ray(player, to, 3, ClipContext.Fluid.NONE, ClipContext.Block.COLLIDER);
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    /** A short tuft may hide the crosshair point but the ground is still
     * visible through it. An actual click must always use the normal outline. */
    static BlockHitResult soil(ServerPlayer player, Vec3 to) {
        return ray(player, to, RANGE, ClipContext.Fluid.ANY, ClipContext.Block.COLLIDER);
    }

    /** What lies behind and under loose grass, for choosing a place. The click there aims at the grass itself, see {@link Place#support}. */
    static BlockHitResult throughGrass(ServerPlayer player, Vec3 to, int range) {
        return ray(player, to, range, ClipContext.Fluid.ANY, ClipContext.Block.OUTLINE, NavigationTerrain::cover);
    }

    /**
     * Leaves are cutout blocks that never occlude: a player sees a trunk through a crown. This ray, for
     * spotting only, passes through leaf blocks and stops at the first other surface. Breaking or placing
     * still aims with {@link #aim}, where a leaf in the way is the block under the crosshair.
     */
    static BlockHitResult throughLeaves(ServerPlayer player, Vec3 to) {
        return ray(player, to, VIEW, ClipContext.Fluid.NONE, ClipContext.Block.OUTLINE, state -> state.is(BlockTags.LEAVES) || curtain(state));
    }

    /**
     * Grass and ferns are drawn with holes. Whoever stands in a meadow sees the ground between the blades, and what lies
     * behind them. For looking only: a click still ends at the first tuft.
     */
    static BlockHitResult throughGrass(ServerPlayer player, Vec3 to, int range, ClipContext.Fluid fluids) {
        return ray(player, to, range, fluids, ClipContext.Block.OUTLINE, NavigationTerrain::cover);
    }

    /** As a person looks: through grass and through a window. */
    static BlockHitResult throughGlass(ServerPlayer player, Vec3 to, int range, ClipContext.Fluid fluids) {
        return ray(player, to, range, fluids, ClipContext.Block.OUTLINE, state -> NavigationTerrain.cover(state) || glass(state));
    }

    static boolean glass(BlockState state) {
        return state.getBlock() instanceof net.minecraft.world.level.block.TransparentBlock || state.is(Blocks.GLASS_PANE)
                || state.getBlock() instanceof net.minecraft.world.level.block.StainedGlassPaneBlock;
    }

    /** True when {@code pos} is the first non-leaf surface on the line of sight to its centre. */
    static boolean spots(ServerPlayer player, BlockPos pos) {
        return hits(throughLeaves(player, Vec3.atCenterOf(pos)), pos);
    }

    private static BlockHitResult ray(ServerPlayer player, Vec3 to, int range, ClipContext.Fluid fluids,
                                      ClipContext.Block shape) {
        return ray(player, to, range, fluids, shape, null);
    }

    private static BlockHitResult ray(ServerPlayer player, Vec3 to, int range, ClipContext.Fluid fluids,
                                      ClipContext.Block shape, Predicate<BlockState> sheer) {
        var level = player.level();
        var eye = player.getEyePosition();
        if (range < 1 || range > VIEW || eye.distanceToSqr(to) > Math.min(VIEW * VIEW + 0.01, (range + 1) * (range + 1))) return null;
        var from = BlockPos.containing(eye);
        var end = BlockPos.containing(to);
        var look = sheer != null ? new Sheer(eye, to, shape, fluids, player, sheer) : new ClipContext(eye, to, shape, fluids, player);
        if (range == VIEW && whole(level, from, end)) return EyeRay.clip(level, look);
        // At the rim of loaded terrain a shorter ray may still have an unobstructed hit.
        if (range == VIEW && eye.distanceToSqr(to) > 32 * 32 && !NavigationTerrain.loaded(level, from, end)) {
            var direction = to.subtract(eye).normalize();
            int length = (int) eye.distanceTo(to);
            do {
                length -= 8;
                to = eye.add(direction.scale(length));
                end = BlockPos.containing(to);
            } while (length > 8 && !NavigationTerrain.loaded(level, from, end));
            // A clipped miss is never evidence of empty space beyond the loaded area.
            var clipped = ray(player, to, length, fluids, shape, sheer);
            return clipped != null && clipped.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK ? clipped : null;
        }
        for (int x = Math.min(from.getX(), end.getX()) >> 4; x <= Math.max(from.getX(), end.getX()) >> 4; x++) {
            for (int z = Math.min(from.getZ(), end.getZ()) >> 4; z <= Math.max(from.getZ(), end.getZ()) >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return null;
            }
        }
        return EyeRay.clip(level, look);
    }

    private static final int CHUNKS = VIEW / 16, AGE = 20;
    private record Square(ServerLevel level, int x, int z, int at, boolean whole) {}
    /** The answers of the last second, one for each chunk that somebody has looked from, and the latest of them. */
    private static final Square[] SQUARES = new Square[32];
    private static Square latest;
    private static int next;

    /**
     * Whether all is loaded that a long look from here can cross, whichever way it goes. Up to 25 of them leave from the same place in a tick, and each asked for
     * up to 49 chunks twice. Looks at a square of thirteen by thirteen chunks, once in {@link #AGE} ticks for each chunk that somebody stands in. Where a part is
     * missing every look asks for its own, and where one was given up since then a look that comes to it ends without an answer, see {@link EyeRay}.
     */
    private static boolean whole(ServerLevel level, BlockPos from, BlockPos end) {
        int x = from.getX() >> 4, z = from.getZ() >> 4, now = level.getServer().getTickCount();
        if (Math.abs((end.getX() >> 4) - x) > CHUNKS || Math.abs((end.getZ() >> 4) - z) > CHUNKS) return false;
        if (counts(latest, level, x, z, now)) return latest.whole;
        for (var square : SQUARES) if (counts(square, level, x, z, now)) return (latest = square).whole;
        boolean whole = true;
        var chunks = level.getChunkSource();
        for (int dx = -CHUNKS; dx <= CHUNKS && whole; dx++) for (int dz = -CHUNKS; dz <= CHUNKS && whole; dz++)
            whole = chunks.hasChunk(x + dx, z + dz) && chunks.getChunkNow(x + dx, z + dz) != null;
        SQUARES[next] = latest = new Square(level, x, z, now, whole);
        next = (next + 1) % SQUARES.length;
        return whole;
    }

    private static boolean counts(Square square, ServerLevel level, int x, int z, int now) {
        // An age below zero belongs to a server that counts from the start again.
        return square != null && square.level == level && square.x == x && square.z == z && now >= square.at && now - square.at < AGE;
    }

    /** A clip that treats blocks one can look through as empty space, the way they render. */
    private static final class Sheer extends ClipContext {
        private final Predicate<BlockState> sheer;

        Sheer(Vec3 from, Vec3 to, ClipContext.Block shape, ClipContext.Fluid fluids, Entity entity, Predicate<BlockState> sheer) {
            super(from, to, shape, fluids, entity);
            this.sheer = sheer;
        }

        @Override public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            return sheer.test(state) ? Shapes.empty() : super.getBlockShape(state, level, pos);
        }
    }

    /** Wild growth in front of a trunk: tufts, creepers and hanging moss. Drawn with holes like a leaf, walked
     * through, and gone at one stroke. Never a crop, flower or sapling somebody may have planted. */
    static boolean curtain(BlockState state) {
        return state.is(Blocks.PALE_HANGING_MOSS) || state.is(Blocks.VINE) || state.is(Blocks.PALE_MOSS_CARPET)
                || NavigationTerrain.cover(state);
    }

    /** The growth our own eyes are in. Every swing from here meets it first, as it does for a person. */
    static BlockHitResult tangled(EntityPlayerMPFake player) {
        var eye = player.getEyePosition();
        var cell = BlockPos.containing(eye);
        if (!Protection.permits(player, cell) || !curtain(player.level().getBlockState(cell))) return null;
        return crosshair(player, cell, eye.add(player.getViewVector(1)), ClipContext.Fluid.NONE, true);
    }

    static boolean sees(ServerPlayer player, BlockPos pos) {
        return hits(ray(player, Vec3.atCenterOf(pos)), pos);
    }

    static boolean hits(BlockHitResult hit, BlockPos expected) {
        return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(expected)
                && !hit.isInside();
    }

    /** Return the authoritative hit under the crosshair, including reach and entity obstruction. */
    static BlockHitResult aim(EntityPlayerMPFake player, BlockPos target, Vec3 point) {
        return aim(player, target, point, ClipContext.Fluid.NONE);
    }

    static BlockHitResult aim(EntityPlayerMPFake player, BlockPos target, Vec3 point, ClipContext.Fluid fluids) {
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)
                || !hits(ray(player, point, RANGE, fluids), target)) return null;
        return crosshair(player, target, point, fluids, false);
    }

    /** Only the block physically around the eyes can be hit from inside.
     * The general sight and interaction checks continue to reject inside hits. */
    static BlockHitResult buriedHead(EntityPlayerMPFake player, BlockPos target) {
        var eye = player.getEyePosition();
        if (!target.equals(BlockPos.containing(eye))
                || !player.isInWall() && !(player.isInPowderSnow
                    && player.level().getBlockState(target).is(net.minecraft.world.level.block.Blocks.POWDER_SNOW))
                    && !NavigationTerrain.cover(player.level().getBlockState(target))
                || !target.equals(player.blockPosition().above()) || !Protection.permits(player, target)
                || !player.isWithinBlockInteractionRange(target, 0)) return null;
        return crosshair(player, target, eye.add(0, -1, 0), ClipContext.Fluid.ANY, true);
    }

    private static BlockHitResult crosshair(EntityPlayerMPFake player, BlockPos target, Vec3 point,
                                           ClipContext.Fluid fluids, boolean inside) {
        Survival.inputs(player).lookAt(point);
        player.setYHeadRot(player.getYRot());
        var eye = player.getEyePosition();
        var end = eye.add(player.getViewVector(1).scale(Math.min(4.5, player.blockInteractionRange())));
        var hit = ray(player, end, RANGE, fluids);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(target)
                || hit.isInside() != inside) return null;
        var box = new AABB(eye, hit.getLocation()).inflate(0.5);
        for (var other : player.level().getEntities(player, box, Entity::isPickable)) {
            var bounds = other.getBoundingBox().inflate(other.getPickRadius());
            if (bounds.contains(eye) || bounds.clip(eye, hit.getLocation()).isPresent()) return null;
        }
        return hit;
    }
}
