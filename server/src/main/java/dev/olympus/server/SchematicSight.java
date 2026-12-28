package dev.olympus.server;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * What a schematic crew has seen of its site. A cell becomes known only when a worker's line of sight reaches it,
 * when a worker stands in it, or through the crew's own verified work there. Teammates share what they see.
 * Planning reads only known cells, so a worker outside a finished wall plans through the interior it saw while
 * building, not through cells nobody saw.
 */
final class SchematicSight {
    static final int RAYS_PER_TICK = 12;
    private static final int WAYS = 900;
    /** Ticks for one look in every direction. */
    static final int ROUND = WAYS / RAYS_PER_TICK;
    private static final double RANGE = 16;
    private static final double STEP = 0.3;
    private static final double REACH = 6;
    private static final Vec3[] DIRECTIONS = directions(WAYS);

    private final LongOpenHashSet seen = new LongOpenHashSet();
    /** Blocks to each side of that box that somebody has seen as well. The work on the house asks nothing of it. */
    static final int ROUND_IT = 8;
    private final LongOpenHashSet round = new LongOpenHashSet();
    private final AABB bounds;
    private final Map<UUID, Integer> cursors = new HashMap<>();
    private Consumer<BlockPos> struck = pos -> {};

    SchematicSight(BlockPos min, BlockPos max) {
        bounds = new AABB(Vec3.atLowerCornerOf(min), Vec3.atLowerCornerOf(max).add(1, 1, 1));
    }

    boolean known(BlockPos pos) { return seen.contains(pos.asLong()); }

    /** Told of the block at which each look of {@link #look} ends, also when it was known before. Up to twelve a tick for each worker. */
    void strikes(Consumer<BlockPos> struck) { this.struck = struck; }

    /** The same with the ground round it, where the furnaces and tables of the crew stand. */
    boolean knownRound(BlockPos pos) { return known(pos) || round.contains(pos.asLong()); }

    int size() { return seen.size(); }

    /**
     * What stands there, as far as the crew knows. A cell that nobody has seen is open, also when a block stands in it: about fifty blocks
     * of a house from before were called finished for whoever took them on, and nobody had ever seen them.
     */
    BlockState state(BlockGetter level, BlockPos pos) { return known(pos) ? level.getBlockState(pos) : Blocks.AIR.defaultBlockState(); }

    /** The crew built, broke or checked this cell itself. */
    void learn(BlockPos pos) { learn(pos.getX(), pos.getY(), pos.getZ()); }

    private void learn(int x, int y, int z) {
        if (y < bounds.minY || y >= bounds.maxY) return;
        if (x >= bounds.minX && x < bounds.maxX && z >= bounds.minZ && z < bounds.maxZ) seen.add(BlockPos.asLong(x, y, z));
        else if (x >= bounds.minX - ROUND_IT && x < bounds.maxX + ROUND_IT && z >= bounds.minZ - ROUND_IT && z < bounds.maxZ + ROUND_IT) round.add(BlockPos.asLong(x, y, z));
    }

    /** All cells on a line, by a look at every {@link #STEP} blocks of it. About three of them fall into the same cell. */
    void along(Vec3 eye, Vec3 end) {
        int steps = (int) Math.ceil(eye.distanceTo(end) / STEP), lastX = 0, lastY = Integer.MIN_VALUE, lastZ = 0;
        for (int s = 0; s < steps; s++) {
            double part = s / (double) steps;
            int x = Mth.floor(Mth.lerp(part, eye.x, end.x)), y = Mth.floor(Mth.lerp(part, eye.y, end.y)), z = Mth.floor(Mth.lerp(part, eye.z, end.z));
            if (x == lastX && y == lastY && z == lastZ) continue;
            learn(lastX = x, lastY = y, lastZ = z);
        }
    }

    /** A bounded sweep of one worker's surroundings: a few rays a tick, cycling through every direction. */
    void look(ServerPlayer p) {
        var eye = p.getEyePosition();
        if (!bounds.inflate(RANGE).contains(eye)) return;
        var feet = p.blockPosition();
        learn(feet);
        learn(feet.above());
        if (p.onGround()) learn(feet.below());
        int start = cursors.getOrDefault(p.getUUID(), Math.floorMod(p.getUUID().hashCode(), DIRECTIONS.length));
        for (int i = 0; i < RAYS_PER_TICK; i++) cast(p, eye, DIRECTIONS[(start + i) % DIRECTIONS.length]);
        cursors.put(p.getUUID(), (start + RAYS_PER_TICK) % DIRECTIONS.length);
    }

    /** A look on purpose, down one column from a block over its floor to a hard fall below. */
    void glance(ServerPlayer p, BlockPos column) {
        var eye = p.getEyePosition();
        if (!bounds.inflate(RANGE).contains(eye)) return;
        for (int dy = 1; dy >= -5; dy--) {
            var way = Vec3.atCenterOf(column.above(dy)).subtract(eye);
            if (way.lengthSqr() > 0.01) cast(p, eye, way.normalize());
        }
    }

    /** A look on purpose into one cell, for example under the lip of a wall. A few rays, no further than the cell. */
    boolean peek(ServerPlayer p, BlockPos cell) {
        var eye = p.getEyePosition();
        for (var point : FoundationWork.POINTS) {
            if (known(cell)) return true;
            var to = new Vec3(cell.getX() + point[0], cell.getY() + point[1], cell.getZ() + point[2]);
            if (eye.distanceToSqr(to) > REACH * REACH) continue;
            var hit = Sight.throughGrass(p, to, (int) RANGE + 1, ClipContext.Fluid.ANY);
            if (hit != null && (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(cell))) learn(cell);
        }
        return known(cell);
    }

    /**
     * A look on purpose at a cell farther off, for example in a roof or behind a window: at the middle of each side that faces the
     * eye. Three rays at most.
     */
    boolean spot(ServerPlayer p, BlockPos cell) {
        if (known(cell)) return true;
        var eye = p.getEyePosition();
        var middle = Vec3.atCenterOf(cell);
        if (eye.distanceToSqr(middle) > RANGE * RANGE) return false;
        for (var side : Direction.values()) {
            var out = side.getUnitVec3();
            if (eye.subtract(middle).dot(out) < .6) continue;
            // Just under the surface. Along a flat roof a ray to five hundredths below it ends in the block before.
            var hit = Sight.throughGlass(p, middle.add(out.scale(.495)), (int) RANGE + 1, ClipContext.Fluid.ANY);
            if (hit == null || hit.getType() != HitResult.Type.MISS && !hit.getBlockPos().equals(cell)) continue;
            learn(cell);
            return known(cell);
        }
        return false;
    }

    /**
     * One layer of snow hides the block it lies on, and lies on nothing one could sink into. A seen layer is footing,
     * whatever is underneath. Without this a snowy yard is a yard nobody can stand in.
     */
    boolean snowed(BlockGetter level, BlockPos feet) { return known(feet) && snow(level, feet); }

    static boolean snow(BlockGetter level, BlockPos feet) {
        var state = level.getBlockState(feet);
        return state.is(Blocks.SNOW) && state.getCollisionShape(level, feet).isEmpty();
    }

    private void cast(ServerPlayer p, Vec3 eye, Vec3 direction) {
        var to = eye.add(direction.scale(RANGE));
        // In a meadow every other look would end at a tuft, and the crew would not know the ground it stands on.
        var hit = Sight.throughGrass(p, to, (int) RANGE + 1, ClipContext.Fluid.ANY);
        // A ray that cannot be cast, for example into an unloaded chunk, teaches nothing.
        if (hit == null) return;
        along(eye, hit.getType() == HitResult.Type.MISS ? to : hit.getLocation());
        if (hit.getType() != HitResult.Type.BLOCK) return;
        learn(hit.getBlockPos());
        struck.accept(hit.getBlockPos());
    }

    /** Include steep upward views. A worker directly below an eave needs to
     * see the open column above them before planning a climb to the ridge. */
    static Vec3[] directions(int count) {
        var out = new java.util.ArrayList<Vec3>();
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < count; i++) {
            double y = 1 - 2 * (i + 0.5) / count;
            double r = Math.sqrt(1 - y * y);
            out.add(new Vec3(Math.cos(golden * i) * r, y, Math.sin(golden * i) * r));
        }
        return out.toArray(Vec3[]::new);
    }
}
