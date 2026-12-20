package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Choose a visible, flat, dry touchdown cell near a destination while flying toward it. Only cells whose top face
 * the flyer sees, with clear air above and no higher neighbour, qualify. Leaves, liquids, ice, magma, fire, cactus
 * and protected ground never do. Open water is a last resort. A few candidates are checked per tick.
 */
final class LandingSite {
    enum Kind { GROUND, WATER }
    record Site(BlockPos feet, Kind kind) {
        Vec3 point() { return Vec3.atBottomCenterOf(feet); }
        double top() { return kind == Kind.WATER ? feet.getY() - 0.11 : feet.getY(); }
    }

    static final int PER_TICK = 3;
    /** Rays one tick of searching may cast, on top of the flight's own look-ahead. */
    static final int RAYS_PER_TICK = 18;
    private final BlockPos anchor;
    private final List<BlockPos> candidates;
    private final Set<BlockPos> refused = new HashSet<>();
    private final int heights;
    private int next, chosen, recheck;
    private Site site;
    private Site water;

    /** Candidates in rings around a destination's feet position, nearest first. */
    LandingSite(BlockPos feet, int radius) {
        this(feet, radius, 2);
    }

    private LandingSite(BlockPos feet, int radius, int heights) {
        this.anchor = feet.immutable();
        this.heights = heights;
        var cells = new ArrayList<BlockPos>();
        for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++)
            if (dx * dx + dz * dz <= radius * radius) cells.add(feet.offset(dx, 0, dz));
        cells.sort(Comparator.comparingDouble(pos -> pos.distSqr(feet)));
        this.candidates = cells;
    }

    /** A forced landing searches a wide disc ahead at an unknown ground height. */
    static LandingSite ahead(BlockPos feet) { return new LandingSite(feet, 10, 4); }

    BlockPos anchor() { return anchor; }
    Site site() { return site; }
    boolean exhausted() { return site == null && next >= candidates.size(); }

    /** Fall back to water only when no dry cell qualified. */
    Site fallback() { return site != null ? site : water; }

    void refuse(Site rejected) {
        if (rejected == null) return;
        refused.add(rejected.feet());
        if (rejected.equals(site)) site = null;
        if (rejected.equals(water)) water = null;
        next = 0;
    }

    /** Spend this tick's budget on the next candidates. Returns the chosen site, if any. */
    Site search(EntityPlayerMPFake player, SkyView view) {
        if (site != null) return site;
        int start = view.rays();
        for (int budget = 0; budget < PER_TICK && next < candidates.size() && view.rays() - start < RAYS_PER_TICK; budget++) {
            var cell = candidates.get(next);
            // Still out of sight range: wait until closer rather than settle for a cell further from the anchor.
            if (beyond(player, cell)) break;
            next++;
            if (refused.contains(cell)) continue;
            var found = inspect(player, view, cell);
            if (found == null) continue;
            if (found.kind == Kind.GROUND) {
                site = found;
                chosen = next - 1;
                recheck = 0;
                return site;
            }
            if (water == null) water = found;
        }
        return site;
    }

    /**
     * On the approach, look again at the cells nearer the anchor than the chosen one: a grazing view from far out
     * can miss a top face that is plain from closer in. Returns the better site when one qualifies.
     */
    Site closer(EntityPlayerMPFake player, SkyView view) {
        if (site == null || site.kind != Kind.GROUND) return null;
        int start = view.rays();
        for (int budget = 0; budget < PER_TICK && recheck < chosen && view.rays() - start < RAYS_PER_TICK; budget++) {
            var cell = candidates.get(recheck++);
            if (refused.contains(cell)) continue;
            var found = inspect(player, view, cell);
            if (found == null || found.kind != Kind.GROUND) continue;
            site = found;
            chosen = recheck - 1;
            recheck = 0;
            return site;
        }
        return null;
    }

    boolean rechecked() { return site == null || recheck >= chosen; }

    private static boolean beyond(EntityPlayerMPFake player, BlockPos cell) {
        return player.getEyePosition().distanceTo(Vec3.atCenterOf(cell)) > SkyView.RANGE - 2;
    }

    /** Check a column at the anchor height and the heights next to it. */
    private Site inspect(EntityPlayerMPFake player, SkyView view, BlockPos cell) {
        var eye = player.getEyePosition();
        if (eye.distanceTo(Vec3.atCenterOf(cell)) > SkyView.RANGE - 2) return null;
        for (int dy = 0; dy <= heights * 2; dy++) {
            int offset = (dy + 1) / 2 * (dy % 2 == 1 ? 1 : -1);
            var feet = cell.above(offset);
            var support = feet.below();
            var hit = view.cast(player, eye, new Vec3(feet.getX() + 0.5, feet.getY() - 0.02, feet.getZ() + 0.5));
            if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
            var pos = hit.getBlockPos();
            if (pos.getX() != cell.getX() || pos.getZ() != cell.getZ()) continue;
            if (hit.getDirection() != Direction.UP) continue;
            var state = player.level().getBlockState(pos);
            if (!state.getFluidState().isEmpty()) {
                if (pos.equals(support) && state.is(Blocks.WATER) && player.level().getFluidState(pos).isSource()
                        && player.level().getBlockState(pos.below()).is(Blocks.WATER) && open(player, feet, view))
                    return new Site(feet, Kind.WATER);
                return null;
            }
            if (!pos.equals(support)) continue;
            if (!firm(player, support, state) || !open(player, feet, view) || !level(player, view, feet)) return null;
            return new Site(feet.immutable(), Kind.GROUND);
        }
        return null;
    }

    /** Re-check the chosen touchdown on final approach: still visible, still clear, nobody standing on it. */
    boolean valid(EntityPlayerMPFake player, SkyView view, Site chosen) {
        if (chosen == null) return false;
        var feet = chosen.feet();
        var eye = player.getEyePosition();
        if (eye.distanceTo(chosen.point()) > SkyView.RANGE - 2) return true;
        var hit = view.cast(player, eye, new Vec3(feet.getX() + 0.5, chosen.top() - 0.02, feet.getZ() + 0.5));
        if (hit == null) return true;
        if (hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(feet.below())) {
            // A new block on or beside the pad. Terrain further back only hides it for a moment.
            var at = hit.getLocation();
            if (Math.hypot(at.x - feet.getX() - 0.5, at.z - feet.getZ() - 0.5) < 1.6) return false;
            return true;
        }
        return chosen.kind == Kind.WATER || open(player, feet, view);
    }

    private static boolean firm(EntityPlayerMPFake player, BlockPos support, BlockState state) {
        var level = player.level();
        if (Protection.blocked(level, support) || Protection.blocked(level, support.above())) return false;
        return state.isCollisionShapeFullBlock(level, support) && !state.is(BlockTags.LEAVES)
                && state.getBlock().getFriction() <= 0.65F && !state.is(BlockTags.ICE)
                && !state.is(Blocks.MAGMA_BLOCK) && !state.is(Blocks.SLIME_BLOCK) && !state.is(Blocks.HONEY_BLOCK)
                && !state.is(Blocks.POWDER_SNOW) && !state.is(BlockTags.CAMPFIRES)
                && !PathType.DAMAGING.isForState(state) && !PathType.FIRE.isForState(state);
    }

    /** Clear air for a standing body above the support, and no visible body already on it. */
    private static boolean open(EntityPlayerMPFake player, BlockPos feet, SkyView view) {
        var level = player.level();
        var eye = player.getEyePosition();
        for (double height : new double[]{0.4, 1.4, 2.4}) {
            var point = new Vec3(feet.getX() + 0.5, feet.getY() + height, feet.getZ() + 0.5);
            var ray = view.cast(player, eye, point);
            var pos = BlockPos.containing(point);
            if (ray == null || ray.getType() != HitResult.Type.MISS && eye.distanceToSqr(ray.getLocation()) < eye.distanceToSqr(point) - 0.01)
                return false;
            var state = level.getBlockState(pos);
            if (!(state.isAir() || NavigationTerrain.cover(state))) return false;
        }
        var space = new AABB(feet).expandTowards(0, 1, 0).inflate(0.6, 0, 0.6);
        return level.getEntities(player, space, e -> e instanceof net.minecraft.world.entity.LivingEntity && e.isAlive() && !e.isSpectator() && !e.isInvisibleTo(player)
                && player.hasLineOfSight(e)).isEmpty();
    }

    /**
     * No neighbour of the touchdown stands higher, and nothing seen within two cells of it is more than a block higher.
     * A raised edge would catch a slow glide.
     */
    private static boolean level(EntityPlayerMPFake player, SkyView view, BlockPos feet) {
        var eye = player.getEyePosition();
        for (var side : Direction.Plane.HORIZONTAL) {
            var near = feet.relative(side);
            var hit = view.cast(player, eye, new Vec3(near.getX() + 0.5, feet.getY() - 0.02, near.getZ() + 0.5));
            if (hit == null) return false;
            // Anything at or above the feet beside the pad is a raised edge or an obstacle.
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().getY() >= feet.getY()) return false;
        }
        // A slow touchdown still slides a block or so. Keep clear of fences, walls, trunks and other tall things
        // already seen two cells out from the pad, where that slide would end. Memory only: no further rays.
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            int x = feet.getX() + dx, z = feet.getZ() + dz;
            if ((dx != 0 || dz != 0) && view.seen(x, z) && view.top(x, z) > feet.getY() + 1.01) return false;
        }
        return true;
    }
}
