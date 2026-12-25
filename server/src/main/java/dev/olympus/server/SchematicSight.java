package dev.olympus.server;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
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
    private static final double RANGE = 16;
    private static final double STEP = 0.3;
    private static final double REACH = 6;
    private static final Vec3[] DIRECTIONS = directions(900);

    private final LongOpenHashSet seen = new LongOpenHashSet();
    private final AABB bounds;
    private final Map<UUID, Integer> cursors = new HashMap<>();

    SchematicSight(BlockPos min, BlockPos max) {
        bounds = new AABB(Vec3.atLowerCornerOf(min), Vec3.atLowerCornerOf(max).add(1, 1, 1));
    }

    boolean known(BlockPos pos) { return seen.contains(pos.asLong()); }

    int size() { return seen.size(); }

    /** The crew built, broke or checked this cell itself. */
    void learn(BlockPos pos) {
        if (bounds.contains(Vec3.atCenterOf(pos))) seen.add(pos.asLong());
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
     * One layer of snow hides the block it lies on, and lies on nothing one could sink into. A seen layer is footing,
     * whatever is underneath. Without this a snowy yard is a yard nobody can stand in.
     */
    boolean snowed(BlockGetter level, BlockPos feet) {
        if (!known(feet)) return false;
        var state = level.getBlockState(feet);
        return state.is(Blocks.SNOW) && state.getCollisionShape(level, feet).isEmpty();
    }

    private void cast(ServerPlayer p, Vec3 eye, Vec3 direction) {
        var to = eye.add(direction.scale(RANGE));
        // In a meadow every other look would end at a tuft, and the crew would not know the ground it stands on.
        var hit = Sight.throughGrass(p, to, (int) RANGE + 1, ClipContext.Fluid.ANY);
        // A ray that cannot be cast, for example into an unloaded chunk, teaches nothing.
        if (hit == null) return;
        var end = hit.getType() == HitResult.Type.MISS ? to : hit.getLocation();
        double length = eye.distanceTo(end);
        int steps = (int) Math.ceil(length / STEP);
        for (int s = 0; s < steps; s++) learn(BlockPos.containing(eye.lerp(end, s / (double) steps)));
        if (hit.getType() == HitResult.Type.BLOCK) learn(hit.getBlockPos());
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
