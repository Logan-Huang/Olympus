package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Session-only opt-in. Inspect a few nearby receipts and repair only a visibly empty cell. */
final class Maintenance {
    private final Set<Agent> enabled = new HashSet<>();
    private final Map<Agent, Integer> cursor = new HashMap<>();
    private final Map<Agent, Integer> next = new HashMap<>();

    String set(Agent agent, boolean value) {
        if (value) enabled.add(agent);
        else enabled.remove(agent);
        return agent.alias() + " automatic shelter repairs " + (value ? "enabled in civilization mode" : "disabled");
    }

    Skill inspect(Agent agent, EntityPlayerMPFake player, java.util.List<ProjectJournal.Entry> completed,
                  Tasks tasks, int tick) {
        if (!enabled.contains(agent) || completed.isEmpty() || tick < next.getOrDefault(agent, 0)
                || player.level() != player.level().getServer().overworld()) return null;
        var project = completed.stream().min(java.util.Comparator.comparingDouble(p ->
                player.distanceToSqr(p.x() + p.width() / 2.0, p.y(), p.z() + p.depth() / 2.0))).orElseThrow();
        var cells = project.cells();
        var inventory = MenuActions.inventory(player);
        int start = cursor.computeIfAbsent(agent, ignored -> {
            int closest = 0;
            double distance = Double.POSITIVE_INFINITY;
            for (int i = 0; i < cells.size(); ++i) {
                var b = cells.get(i);
                if (b.role() != Blueprint.Role.WALL) continue;
                double d = player.distanceToSqr(project.x() + b.x() + 0.5, project.y() + b.y(), project.z() + b.z() + 0.5);
                if (d < distance) {
                    distance = d;
                    closest = i;
                }
            }
            return closest;
        });
        // At most four actual sight checks per review. Never inspect a chest, door, light or hidden cell.
        int checked = 0;
        for (int i = 0; i < cells.size() && checked < 4; i++) {
            int index = (start + i) % cells.size();
            cursor.put(agent, index + 1);
            var b = cells.get(index);
            if (b.role() != Blueprint.Role.WALL && b.role() != Blueprint.Role.ROOF && b.role() != Blueprint.Role.TRIM) continue;
            if (!HouseEnvelope.family(b.item(), "_planks")) continue;
            var target = new BlockPos(project.x() + b.x(), project.y() + b.y(), project.z() + b.z());
            if (!player.isWithinBlockInteractionRange(target, 0) || !Protection.permits(player, target)
                    || inventory.stream().noneMatch(s -> s.count() > 0 && s.id().equals(b.item()))) continue;
            checked++;
            if (!visibleGap(player, target)) continue;
            next.put(agent, tick + 1200);
            return tasks.place(b.item(), target);
        }
        return null;
    }

    private static boolean visibleGap(EntityPlayerMPFake player, BlockPos target) {
        var floor = target.below();
        if (!Protection.permits(player, floor)) return false;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var edge = Vec3.atBottomCenterOf(target).add(0, -0.003, 0).add(direction.getUnitVec3().scale(0.32));
            var hit = Sight.ray(player, edge);
            if (Sight.hits(hit, floor) && hit.getDirection() == Direction.UP) {
                return player.level().getBlockState(target).isAir();
            }
        }
        return false;
    }
}
