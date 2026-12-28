package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Last visible upper face in each observed overworld column. No heightmaps or chunk requests. */
final class LiveTerrain {
    private static final int CAPACITY = 4_000;
    private static final int RANGE = 12;
    private static final List<Offset> OFFSETS = offsets();

    record Cell(int x, int y, int z, String block) {}
    private record Offset(int x, int z) {
        int distanceSquared() { return x * x + z * z; }
    }

    private final LinkedHashMap<Long, Cell> columns = new LinkedHashMap<>();
    private final int[] cursors;
    private int next;

    private final Discoveries discoveries;

    LiveTerrain(int rosterSize) { this(rosterSize, new Discoveries(new StudioPalette(), System::currentTimeMillis)); }
    LiveTerrain(int rosterSize, Discoveries discoveries) {
        this.discoveries = discoveries;
        cursors = new int[rosterSize];
    }

    List<Cell> cells() {
        return List.copyOf(columns.values());
    }

    Cell seen(int x, int z) {
        return columns.get(((long)x << 32) | (z & 0xffffffffL));
    }

    void sample(ServerLevel overworld, EntityPlayerMPFake[] players, int budget) {
        if (players.length == 0) return;
        int rays = 0;
        int skipped = 0;
        while (rays < budget && skipped < players.length) {
            int index = next;
            next = (next + 1) % players.length;
            var player = players[index];
            if (player == null || player.level() != overworld || !player.isAlive()
                    || player.isSpectator() || player.isSleeping()) {
                skipped++;
                continue;
            }
            skipped = 0;
            rays++;
            int sequence = cursors[index];
            cursors[index] = (sequence + 1) % (3 * OFFSETS.size());
            var offset = OFFSETS.get(sequence % OFFSETS.size());
            observe(overworld, player, offset, height(sequence / OFFSETS.size()));
        }
    }

    /**
     * Sweeps level, lower and higher surfaces on successive passes. Water stands a ninth of a block lower than the ground beside it, and
     * a look that ended above it did not tell anybody on the bank of the pond in front of them.
     */
    static double height(int pass) {
        return switch (pass) {
            case 0 -> -0.15;
            case 1 -> -1.15;
            default -> 0.85;
        };
    }

    private void observe(ServerLevel level, EntityPlayerMPFake player, Offset offset, double height) {
        var eye = player.getEyePosition();
        var to = new Vec3(player.getBlockX() + offset.x + 0.5, player.getY() + height,
                player.getBlockZ() + offset.z + 0.5);
        var end = BlockPos.containing(to);
        if (!level.getWorldBorder().isWithinBounds(end)
                || !NavigationTerrain.loaded(level, BlockPos.containing(eye), end)) return;
        var hit = level.clip(new ClipContext(eye, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP) return;
        var pos = hit.getBlockPos();
        var state = level.getBlockState(pos);
        if (state.isAir()) return;
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        var block = id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
        discoveries.seen(block, () -> FieldOfView.witness(player, pos));
        long column = ((long) pos.getX() << 32) | (pos.getZ() & 0xffffffffL);
        columns.putLast(column, new Cell(pos.getX(), pos.getY(), pos.getZ(), block));
        if (columns.size() > CAPACITY) columns.pollFirstEntry();
    }

    private static List<Offset> offsets() {
        var result = new ArrayList<Offset>();
        for (int x = -RANGE; x <= RANGE; ++x) {
            for (int z = -RANGE; z <= RANGE; ++z) {
                var offset = new Offset(x, z);
                if (offset.distanceSquared() <= RANGE * RANGE) result.add(offset);
            }
        }
        result.sort(Comparator.comparingInt(Offset::distanceSquared));
        return List.copyOf(result);
    }
}
