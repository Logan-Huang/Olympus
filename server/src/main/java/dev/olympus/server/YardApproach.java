package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.NavigationRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/** After a failed long walk, change the view before targeting the same bench again. */
final class YardApproach implements Skill {
    private final BlockPos yard;
    private final Set<BlockPos> tried;
    private BlockPos from;
    private BlockPos choice;
    private double best = Double.NEGATIVE_INFINITY;
    private int sample;
    private int ticks;
    private Skill crossing;
    private final Navigator navigator = new Navigator();

    YardApproach(BlockPos yard, Set<BlockPos> tried) {
        this.yard = yard;
        this.tried = tried;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (!Farm.ready(player)) return Outcome.FAILED;
        if (crossing != null) return crossing.tick(player);
        if (++ticks > 160) return Outcome.FAILED;
        if (sample < 24) {
            if (!player.onGround() || player.getDeltaMovement().horizontalDistance() > 0.03) return Outcome.RUNNING;
            var terrain = new NavigationTerrain(player, true);
            if (from == null) {
                from = player.blockPosition().immutable();
                tried.add(from);
                crossing = ShoreHop.find(player, terrain);
                if (crossing != null) return Outcome.RUNNING;
            }
            if (!from.equals(player.blockPosition())) return Outcome.FAILED;
            for (int n = 0; n < 3 && sample < 24; n++, sample++) {
                var ray = Vec3.directionFromRotation(0, (sample % 8) * 45);
                int distance = sample < 8 ? 5 : sample < 16 ? 3 : 1;
                var cell = new Cell(from.getX() + (int) Math.round(ray.x * distance),
                        from.getZ() + (int) Math.round(ray.z * distance));
                var floor = terrain.at(cell);
                if (!floor.usable() || terrain.leaves(cell) || Math.abs(floor.y() - player.getY()) > 1) continue;
                var goal = new BlockPos(cell.x(), (int) Math.round(floor.y()), cell.z());
                if (tried.contains(goal) || !Protection.permits(player, goal)) continue;
                // Favor a different line around the obstacle over the blocked direct route.
                double dx = yard.getX() - from.getX(), dz = yard.getZ() - from.getZ();
                double side = Math.abs(dx * (goal.getZ() - from.getZ()) - dz * (goal.getX() - from.getX()));
                double gain = Math.sqrt(from.distSqr(yard)) - Math.sqrt(goal.distSqr(yard));
                double score = side / Math.max(1, Math.hypot(dx, dz)) + 0.5 * gain;
                if (yard.getY() >= from.getY()) score += 2 * (floor.y() - from.getY());
                if (score > best) {
                    best = score;
                    choice = goal;
                }
            }
            if (sample < 24) return Outcome.RUNNING;
            if (choice == null) return Outcome.FAILED;
            tried.add(choice);
            Olympus.LOG.info("event=yard_detour agent={} from={} to={}", player.getScoreboardName(),
                    from.toShortString(), choice.toShortString());
        }
        return switch (navigator.tick(player, Vec3.atBottomCenterOf(choice), 0.32)) {
            case ARRIVED -> Outcome.SUCCESS;
            case WALKING -> Outcome.RUNNING;
            default -> Outcome.FAILED;
        };
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (crossing != null) crossing.stop(player);
        navigator.stop(player);
    }

    @Override public String detail() {
        return crossing != null ? crossing.detail() : choice == null || sample < 24 ? "scouting a route back to the yard"
                : "returning around a barrier via " + choice.toShortString();
    }
}
