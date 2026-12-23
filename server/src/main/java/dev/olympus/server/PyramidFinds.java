package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;

/** Sightings are approach hints only. The worker must see the floor mosaic before cutting. */
final class PyramidFinds {
    private record Hint(Direction front, int tick) {}
    private final LinkedHashMap<BlockPos, Hint> sites = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Integer> cooldown = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, Integer> inspected = new LinkedHashMap<>();

    private int lastOrange = -1;

    void seen(EntityPlayerMPFake p, BlockPos pos, BlockState state, Direction face, int tick) {
        if (state.is(Blocks.DYED_TERRACOTTA.blue())) {
            var hint = sites.get(pos);
            var front = hint == null ? Direction.getApproximateNearest(p.getX() - pos.getX() - .5, 0,
                    p.getZ() - pos.getZ() - .5) : hint.front();
            remember(sites, pos, new Hint(front.getAxis().isVertical() ? Direction.NORTH : front, tick));
            return;
        }
        boolean orange = state.is(Blocks.DYED_TERRACOTTA.orange());
        if ((!orange && !state.is(Blocks.CHISELED_SANDSTONE)) || face.getAxis().isVertical()
                || tick < inspected.getOrDefault(pos, 0)) return;
        // Naturally orange badlands should not trigger a burst of extra sight checks.
        if (orange && tick == lastOrange) return;
        if (orange) lastOrange = tick;
        remember(inspected, pos, tick + 80);
        if (!orange && entrance(p, pos, face, tick)) return;
        // A tower band or either orange jamb can be the first surface an
        // explorer notices. Use the pattern to aim, then verify each face.
        var row = orange ? pos : pos.above();
        for (int n : orange ? new int[]{-1, 1, -8, 8} : new int[]{-8, 8}) {
            var lintel = row.relative(face.getClockWise(), n);
            if (face(p, lintel, face, Blocks.CHISELED_SANDSTONE) && entrance(p, lintel, face, tick)) return;
        }
    }

    private boolean entrance(EntityPlayerMPFake p, BlockPos pos, Direction front, int tick) {
        var side = front.getClockWise();
        var orange = Blocks.DYED_TERRACOTTA.orange();
        if (!face(p, pos.relative(side), front, orange) || !face(p, pos.relative(side, -1), front, orange)) return false;
        for (int n : new int[]{-8, 8}) {
            var band = pos.relative(side, n).below();
            if (face(p, band, front, Blocks.CHISELED_SANDSTONE) && face(p, band.above(), front, orange)) {
                // Walking through the doorway can expose the back of the same lintel.
                if (!sites.containsKey(pos.relative(front, 10).below(5)))
                    remember(sites, pos.relative(front, -10).below(5), new Hint(front, tick));
                return true;
            }
        }
        return false;
    }

    private static boolean face(EntityPlayerMPFake p, BlockPos pos, Direction front, net.minecraft.world.level.block.Block block) {
        var point = Vec3.atCenterOf(pos).add(front.getUnitVec3().scale(.499));
        return Sight.hits(Sight.ray(p, point), pos) && Protection.permits(p, pos) && p.level().getBlockState(pos).is(block);
    }

    private static <T> void remember(LinkedHashMap<BlockPos, T> memory, BlockPos pos, T value) {
        memory.putLast(pos.immutable(), value);
        if (memory.size() > 32) memory.pollFirstEntry();
    }

    Skill plan(EntityPlayerMPFake p, Tasks tasks) {
        return plan(p, tasks, 64);
    }

    Skill plan(EntityPlayerMPFake p, Tasks tasks, int radius) {
        if (sites.isEmpty() || !Farm.ready(p) || !p.onGround() || p.getHealth() < 14
                || p.getFoodData().getFoodLevel() < 9 || p.getInventory().getFreeSlot() < 0) return null;
        int uses = 0;
        for (var tool : p.getInventory().getNonEquipmentItems())
            if (tool.is(ItemTags.PICKAXES)) uses += Math.max(0, FieldKit.usesLeft(tool) - 2);
        if (uses < 36) return null;
        int now = p.level().getServer().getTickCount();
        for (var entry : sites.entrySet()) {
            var center = entry.getKey();
            var hint = entry.getValue();
            if (now - hint.tick() > 2400 || now < cooldown.getOrDefault(center, 0)
                    || p.blockPosition().distSqr(center) > radius * radius
                    || !VillageFinds.allowed(p, tasks.claims(), center)) continue;
            var trip = new PyramidTrip(tasks, center, hint.front(), this);
            if (tasks.claims().acquire(p, center, trip)) {
                remember(cooldown, center, now + 200);
                Olympus.LOG.info("event=pyramid_scout agent={} center={} front={}", p.getScoreboardName(),
                        center.toShortString(), hint.front());
                return trip;
            }
        }
        return null;
    }

    void finished(BlockPos center, int tick) {
        remember(cooldown, center, tick + 24000);
    }
}
