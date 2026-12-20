package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Terrain a flyer has actually seen. Each tick casts a capped fan of rays from the eyes along and below the
 * flight path, stops at unloaded chunks, and remembers the highest surface seen in each column. A wall seen only
 * from the side is taken to stand one block higher until a top face at least that high shows in its column. Unseen
 * columns borrow the highest sighting in their 8 by 8 tile and its neighbours.
 */
final class SkyView implements FlightPlan.Ground {
    static final int RAYS_PER_TICK = 8;
    static final double RANGE = 96;
    private static final int TILE = 3;
    private static final int LIMIT = 12_000;
    // Elevation of the forward rays, in degrees above the flight path.
    private static final double[] FAN = {14, 6, 0, -5, -11, -19, -30, -48, -70, -89};
    private static final double[] SIDES = {0, 24, -24, 48, -48};
    private final Map<Long, Double> tops = new HashMap<>();
    // The highest top face actually seen in each column. A higher side hit still needs its guess.
    private final Map<Long, Double> faces = new HashMap<>();
    private final Map<Long, Double> tiles = new HashMap<>();
    private int sweep;
    private int rays;

    int rays() { return rays; }

    /** Keep what an earlier pilot of the same body saw. */
    void copyFrom(SkyView other) {
        tops.putAll(other.tops);
        faces.putAll(other.faces);
        tiles.putAll(other.tiles);
    }

    @Override public double top(int x, int z) {
        var seen = tops.get(key(x, z));
        if (seen != null) {
            var face = faces.get(key(x, z));
            return face != null && face >= seen - 1e-6 ? seen : seen + 1;
        }
        double best = Double.NaN;
        int tx = x >> TILE, tz = z >> TILE;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var tile = tiles.get(key(tx + dx, tz + dz));
            if (tile != null && !(tile <= best)) best = tile;
        }
        return best;
    }

    /** Whether this exact column was seen. */
    boolean seen(int x, int z) { return tops.containsKey(key(x, z)); }

    /** {@code face}: the top of the column was seen at {@code y}. Otherwise the column reaches at least that high. */
    void remember(int x, int z, double y, boolean face) {
        if (tops.size() > LIMIT) {
            tops.clear();
            faces.clear();
            tiles.clear();
        }
        tops.merge(key(x, z), y, Math::max);
        if (face) faces.merge(key(x, z), y, Math::max);
        tiles.merge(key(x >> TILE, z >> TILE), face ? y : y + 1, Math::max);
    }

    /** Look ahead along the heading, then under the predicted path. Bounded by {@link #RAYS_PER_TICK}. */
    void observe(EntityPlayerMPFake player, float heading, Vec3 velocity) {
        var eye = player.getEyePosition();
        // Straight down first: the height above the ground under us matters every tick.
        cast(player, eye, eye.add(0, -RANGE, 0));
        double speed = Math.max(0.4, velocity.horizontalDistance());
        for (int i = 1; i < RAYS_PER_TICK; i++) {
            int index = sweep++;
            double elevation = FAN[index % FAN.length];
            double side = SIDES[(index / FAN.length) % SIDES.length];
            // Lean the fan with the climb or descent so that the zero ray tracks the actual path.
            double path = Math.toDegrees(Math.atan2(velocity.y, speed));
            double pitch = Math.toRadians(Math.clamp(path + elevation, -89.5, 60));
            double yaw = Math.toRadians(heading + side);
            var direction = new Vec3(-Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            cast(player, eye, eye.add(direction.scale(RANGE)));
        }
    }

    /** A single ray. Records the surface or wall it meets. Returns the hit, or null when nothing is visible. */
    BlockHitResult cast(EntityPlayerMPFake player, Vec3 from, Vec3 to) {
        rays++;
        var hit = clip(player, from, to);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return hit;
        var pos = hit.getBlockPos();
        if (Protection.blocked(player.level(), pos)) {
            // Protected ground is never a landing. Treat it as tall terrain.
            remember(pos.getX(), pos.getZ(), pos.getY() + 6, true);
            return hit;
        }
        var side = hit.getDirection().getAxis().isHorizontal();
        // A wall reaches at least this high. Its top is guessed one block higher until it is seen.
        double y = hit.getDirection() == Direction.UP ? hit.getLocation().y
                : side ? Math.max(hit.getLocation().y, pos.getY() + 1) : pos.getY() + 1;
        remember(pos.getX(), pos.getZ(), y, !side);
        return hit;
    }

    /** Visible surface along a segment, clipped at the first unloaded chunk. Fluids count as surfaces. */
    static BlockHitResult clip(EntityPlayerMPFake player, Vec3 from, Vec3 to) {
        var level = player.level();
        double length = from.distanceTo(to);
        if (!(length > 0.01)) return null;
        var direction = to.subtract(from).scale(1 / length);
        length = Math.min(length, RANGE);
        // Shorten the ray until every chunk it crosses is already loaded. Never load terrain by looking.
        while (length > 2) {
            var end = from.add(direction.scale(length));
            if (loaded(player, from, end)) break;
            length -= 16;
        }
        if (length <= 2) return null;
        var end = from.add(direction.scale(length));
        int bottom = level.getMinY();
        if (end.y < bottom) end = from.add(direction.scale(Math.max(0.5, (from.y - bottom) / Math.max(1e-6, -direction.y))));
        return level.clip(new ClipContext(from, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, player));
    }

    static boolean loaded(EntityPlayerMPFake player, Vec3 from, Vec3 to) {
        var level = player.level();
        int x0 = Math.min(BlockPos.containing(from).getX(), BlockPos.containing(to).getX()) >> 4;
        int x1 = Math.max(BlockPos.containing(from).getX(), BlockPos.containing(to).getX()) >> 4;
        int z0 = Math.min(BlockPos.containing(from).getZ(), BlockPos.containing(to).getZ()) >> 4;
        int z1 = Math.max(BlockPos.containing(from).getZ(), BlockPos.containing(to).getZ()) >> 4;
        if ((x1 - x0 + 1) * (z1 - z0 + 1) > 64) return false;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (level.getChunkSource().getChunkNow(x, z) == null) return false;
        return level.getWorldBorder().isWithinBounds(BlockPos.containing(to));
    }

    private static long key(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }
}
